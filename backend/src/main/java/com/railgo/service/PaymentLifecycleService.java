package com.railgo.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.railgo.dto.PaymentDto;
import com.railgo.entity.*;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.exception.UnauthorizedException;
import com.railgo.repository.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Coordinates server-side PaymentOrder creation, HMAC webhook verification,
 * provider checkout verification, idempotent order-to-booking confirmation,
 * late-capture refund compensation, and reconciliation without holding DB locks
 * across remote gateway HTTP calls.
 */
@Service
@Slf4j
public class PaymentLifecycleService {

    private final PaymentOrderRepository paymentOrderRepository;
    private final PaymentProviderEventRepository providerEventRepository;
    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final TrainScheduleRepository trainScheduleRepository;
    private final ReservationHoldRepository reservationHoldRepository;
    private final SeatLegInventoryRepository seatLegInventoryRepository;
    private final QueueEntryRepository queueEntryRepository;
    private final RefundRepository refundRepository;
    private final AdminReconciliationExceptionRepository exceptionRepository;
    private final BookingAuditEventRepository auditEventRepository;
    private final NotificationOutboxService notificationOutboxService;
    private final ReservationQueueService reservationQueueService;
    private final PaymentGatewayRegistry gatewayRegistry;
    private final MockPaymentGateway mockPaymentGateway;
    private final RailwayTimeSupport railwayTimeSupport;
    private final DeadlockRetryHelper deadlockRetryHelper;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate requiresNewTx;

    public PaymentLifecycleService(
            PaymentOrderRepository paymentOrderRepository,
            PaymentProviderEventRepository providerEventRepository,
            PaymentRepository paymentRepository,
            BookingRepository bookingRepository,
            TrainScheduleRepository trainScheduleRepository,
            ReservationHoldRepository reservationHoldRepository,
            SeatLegInventoryRepository seatLegInventoryRepository,
            QueueEntryRepository queueEntryRepository,
            RefundRepository refundRepository,
            AdminReconciliationExceptionRepository exceptionRepository,
            BookingAuditEventRepository auditEventRepository,
            NotificationOutboxService notificationOutboxService,
            ReservationQueueService reservationQueueService,
            PaymentGatewayRegistry gatewayRegistry,
            MockPaymentGateway mockPaymentGateway,
            RailwayTimeSupport railwayTimeSupport,
            DeadlockRetryHelper deadlockRetryHelper,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.paymentOrderRepository = paymentOrderRepository;
        this.providerEventRepository = providerEventRepository;
        this.paymentRepository = paymentRepository;
        this.bookingRepository = bookingRepository;
        this.trainScheduleRepository = trainScheduleRepository;
        this.reservationHoldRepository = reservationHoldRepository;
        this.seatLegInventoryRepository = seatLegInventoryRepository;
        this.queueEntryRepository = queueEntryRepository;
        this.refundRepository = refundRepository;
        this.exceptionRepository = exceptionRepository;
        this.auditEventRepository = auditEventRepository;
        this.notificationOutboxService = notificationOutboxService;
        this.reservationQueueService = reservationQueueService;
        this.gatewayRegistry = gatewayRegistry;
        this.mockPaymentGateway = mockPaymentGateway;
        this.railwayTimeSupport = railwayTimeSupport;
        this.deadlockRetryHelper = deadlockRetryHelper;
        this.objectMapper = objectMapper;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Creates (or retrieves existing non-failed) server-side PaymentOrder for an owned PENDING booking.
     * Remote provider call runs outside DB row locks.
     */
    public PaymentDto.PaymentOrderResponse createOrGetOrderForBooking(String pnr, PaymentMethod method, Long userId) {
        Booking booking = bookingRepository.findByPnrAndUserId(pnr.trim(), userId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr));

        if (booking.getStatus() == BookingStatus.CANCELLED) {
            throw new BadRequestException("Cannot initiate payment for a cancelled booking");
        }
        if (booking.getStatus() == BookingStatus.EXPIRED) {
            throw new BadRequestException("Booking hold expired; please reserve seats again");
        }

        List<PaymentOrder> existingOrders = paymentOrderRepository.findByBookingOrderByCreatedAtDesc(booking);
        for (PaymentOrder existing : existingOrders) {
            if (existing.getStatus() == PaymentOrderStatus.INITIATED
                    || existing.getStatus() == PaymentOrderStatus.PENDING
                    || existing.getStatus() == PaymentOrderStatus.CAPTURED) {
                return toOrderResponse(existing, booking.getStatus(), null, null);
            }
        }

        long amountMinor = booking.getTotalAmountMinor() != null
                ? booking.getTotalAmountMinor()
                : FareService.toMinorUnits(java.math.BigDecimal.valueOf(booking.getTotalAmount()));
        if (amountMinor <= 0) {
            throw new BadRequestException("Order amount must be positive");
        }

        String orderId = "ORD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();
        PaymentGateway gateway = gatewayRegistry.getActiveGateway();
        // Remote call strictly BEFORE/OUTSIDE DB lock transaction
        PaymentGateway.ProviderOrderResult providerResult = gateway.createOrder(
                orderId, amountMinor, "INR", Map.of("pnr", booking.getPnr(), "ownerUserId", String.valueOf(userId)));

        Instant now = railwayTimeSupport.nowInstant();
        Instant expiresAt = booking.getHoldId() != null
                ? reservationHoldRepository.findByHoldId(booking.getHoldId())
                        .map(ReservationHold::getExpiresAt)
                        .orElse(now.plusSeconds(300))
                : now.plusSeconds(300);

        PaymentMethod resolvedMethod = method != null ? method : PaymentMethod.UPI;

        PaymentOrder savedOrder = requiresNewTx.execute(tx -> {
            Booking managedBooking = bookingRepository.findWithLockById(booking.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + pnr));

            List<PaymentOrder> doubleCheck = paymentOrderRepository.findByBookingOrderByCreatedAtDesc(managedBooking);
            for (PaymentOrder existing : doubleCheck) {
                if (existing.getStatus() != PaymentOrderStatus.FAILED && existing.getStatus() != PaymentOrderStatus.EXPIRED) {
                    return existing;
                }
            }

            PaymentOrder order = PaymentOrder.builder()
                    .orderId(orderId)
                    .booking(managedBooking)
                    .holdId(managedBooking.getHoldId())
                    .ownerUserId(userId)
                    .provider(gateway.getProviderCode())
                    .providerOrderId(providerResult.providerOrderId())
                    .amountMinor(amountMinor)
                    .currency("INR")
                    .paymentMethod(resolvedMethod)
                    .status(PaymentOrderStatus.INITIATED)
                    .idempotencyKey("po-" + orderId)
                    .expiresAt(expiresAt)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            PaymentOrder persisted = paymentOrderRepository.saveAndFlush(order);

            auditEventRepository.save(BookingAuditEvent.builder()
                    .actorUserId(userId)
                    .entityType("PAYMENT_ORDER")
                    .entityRef(orderId)
                    .fromState(null)
                    .toState(PaymentOrderStatus.INITIATED.name())
                    .summary("Initiated " + gateway.getProviderCode() + " order for PNR " + managedBooking.getPnr() + " amountMinor=" + amountMinor)
                    .createdAt(now)
                    .build());

            return persisted;
        });

        return toOrderResponse(savedOrder, booking.getStatus(), providerResult.checkoutMode(), providerResult.keyId());
    }

    @Transactional(readOnly = true)
    public PaymentDto.PaymentOrderResponse getOwnedOrder(String orderId, Long userId) {
        PaymentOrder order = paymentOrderRepository.findByOrderIdAndOwnerUserId(orderId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment order not found: " + orderId));
        return toOrderResponse(order, order.getBooking().getStatus(), null, null);
    }

    /**
     * Authoritative webhook verification on raw payload bytes.
     * Deduplicates by (provider, event_id), handles out-of-order/duplicate deliveries,
     * and initiates compensating refund on late capture after expired hold.
     */
    public PaymentDto.WebhookAckResponse processWebhook(String providerPath, byte[] rawPayloadBytes, String signatureHeader) {
        String provider = providerPath == null ? "" : providerPath.trim().toUpperCase();
        PaymentGateway gateway = gatewayRegistry.getByProvider(provider);

        String payloadHash = ReservationHoldService.sha256Hex(new String(rawPayloadBytes, StandardCharsets.UTF_8));
        JsonNode root;
        try {
            root = objectMapper.readTree(rawPayloadBytes);
        } catch (Exception ex) {
            throw new BadRequestException("Malformed webhook JSON payload");
        }

        String eventId = root.path("eventId").asText("").trim();
        String eventType = root.path("eventType").asText("").trim();
        String providerOrderId = root.path("providerOrderId").asText("").trim();
        String providerPaymentId = root.path("providerPaymentId").asText("").trim();
        long amountMinor = root.path("amountMinor").asLong(-1L);
        String currency = root.path("currency").asText("").trim();
        String failureReason = root.path("failureReason").asText(null);

        if (!gateway.verifyWebhookSignature(rawPayloadBytes, signatureHeader)) {
            if (!eventId.isEmpty()) {
                recordProviderEventSafe(provider, eventId, eventType, providerOrderId, providerPaymentId,
                        amountMinor >= 0 ? amountMinor : null, currency, false, "INVALID_SIGNATURE_REJECTED", payloadHash);
            }
            throw new UnauthorizedException("Invalid payment webhook signature");
        }

        if (eventId.isEmpty() || eventType.isEmpty() || providerOrderId.isEmpty()) {
            throw new BadRequestException("Webhook payload requires eventId, eventType, and providerOrderId");
        }

        Optional<PaymentProviderEvent> existingEvent = providerEventRepository.findByProviderAndEventId(provider, eventId);
        if (existingEvent.isPresent()) {
            PaymentOrder po = paymentOrderRepository.findByProviderOrderId(providerOrderId).orElse(null);
            return PaymentDto.WebhookAckResponse.builder()
                    .accepted(true)
                    .duplicate(true)
                    .outcome("DUPLICATE_IGNORED")
                    .orderId(po != null ? po.getOrderId() : null)
                    .orderStatus(po != null ? po.getStatus() : null)
                    .bookingStatus(po != null ? po.getBooking().getStatus() : null)
                    .build();
        }

        LateCaptureCompensationNeeded compensationRef = new LateCaptureCompensationNeeded();
        PaymentDto.WebhookAckResponse ack;

        try {
            ack = deadlockRetryHelper.executeWithDeadlockRetry(() ->
                    requiresNewTx.execute(txStatus -> processVerifiedEventInTx(
                            provider, eventId, eventType, providerOrderId, providerPaymentId,
                            amountMinor, currency, failureReason, payloadHash, compensationRef))
            );
        } catch (DataIntegrityViolationException raceEx) {
            Optional<PaymentProviderEvent> raceWinner = providerEventRepository.findByProviderAndEventId(provider, eventId);
            if (raceWinner.isPresent()) {
                PaymentOrder po = paymentOrderRepository.findByProviderOrderId(providerOrderId).orElse(null);
                return PaymentDto.WebhookAckResponse.builder()
                        .accepted(true)
                        .duplicate(true)
                        .outcome("DUPLICATE_IGNORED")
                        .orderId(po != null ? po.getOrderId() : null)
                        .orderStatus(po != null ? po.getStatus() : null)
                        .bookingStatus(po != null ? po.getBooking().getStatus() : null)
                        .build();
            }
            throw raceEx;
        }

        // Execute external compensating refund call strictly outside DB lock transaction!
        if (compensationRef.refundDbId != null) {
            executeCompensatingRefundExternal(compensationRef);
        }

        return ack;
    }

    /**
     * Verifies a provider checkout callback signature AND reconciles actual provider order state.
     * Rejects forged/missing signatures or uncaptured provider states (never trusts client status).
     */
    public PaymentDto.PaymentOrderResponse verifyCheckoutAndFinalize(
            String orderId,
            PaymentDto.VerifyCheckoutRequest req,
            Long userId) {

        PaymentOrder order = paymentOrderRepository.findByOrderIdAndOwnerUserId(orderId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment order not found: " + orderId));

        PaymentGateway gateway = gatewayRegistry.getByProvider(order.getProvider());
        if (!gateway.verifyCheckoutSignature(order.getProviderOrderId(), req.getProviderPaymentId(), req.getProviderSignature())) {
            throw new UnauthorizedException("Invalid checkout payment signature");
        }

        // Authoritative server-to-provider verification outside DB lock
        PaymentGateway.ProviderOrderSnapshot snapshot = gateway.fetchOrderStatus(order.getProviderOrderId());
        if (!"CAPTURED".equalsIgnoreCase(snapshot.status())) {
            throw new BadRequestException("Payment is not captured on provider gateway (status=" + snapshot.status() + ")");
        }
        if (snapshot.amountMinor() != order.getAmountMinor() || !order.getCurrency().equalsIgnoreCase(snapshot.currency())) {
            throw new BadRequestException("Provider captured amount or currency mismatch");
        }

        String syntheticVerifyEventId = "verify_" + order.getProviderOrderId() + "_" + req.getProviderPaymentId();
        LateCaptureCompensationNeeded compensationRef = new LateCaptureCompensationNeeded();

        if (providerEventRepository.findByProviderAndEventId(order.getProvider(), syntheticVerifyEventId).isEmpty()) {
            try {
                deadlockRetryHelper.executeWithDeadlockRetry(() ->
                        requiresNewTx.execute(tx -> processVerifiedEventInTx(
                                order.getProvider(),
                                syntheticVerifyEventId,
                                "payment.captured",
                                order.getProviderOrderId(),
                                snapshot.providerPaymentId() != null ? snapshot.providerPaymentId() : req.getProviderPaymentId(),
                                snapshot.amountMinor(),
                                snapshot.currency(),
                                null,
                                ReservationHoldService.sha256Hex(syntheticVerifyEventId),
                                compensationRef))
                );
            } catch (DataIntegrityViolationException ignoredConcurrentReplay) {
                // Concurrent webhook or duplicate verify already processed this event cleanly
            }
        }

        if (compensationRef.refundDbId != null) {
            executeCompensatingRefundExternal(compensationRef);
        }

        PaymentOrder updated = paymentOrderRepository.findByOrderId(orderId).orElseThrow();
        return toOrderResponse(updated, updated.getBooking().getStatus(), null, null);
    }

    /**
     * Reconciles order state against authoritative provider API (safe for missing callbacks / crash recovery).
     */
    public PaymentDto.PaymentOrderResponse reconcileOrder(String orderId, Long actorUserId, boolean isAdmin) {
        PaymentOrder order = isAdmin
                ? paymentOrderRepository.findByOrderId(orderId)
                        .orElseThrow(() -> new ResourceNotFoundException("Payment order not found: " + orderId))
                : paymentOrderRepository.findByOrderIdAndOwnerUserId(orderId, actorUserId)
                        .orElseThrow(() -> new ResourceNotFoundException("Payment order not found: " + orderId));

        PaymentGateway gateway = gatewayRegistry.getByProvider(order.getProvider());
        PaymentGateway.ProviderOrderSnapshot snapshot = gateway.fetchOrderStatus(order.getProviderOrderId());

        LateCaptureCompensationNeeded compensationRef = new LateCaptureCompensationNeeded();

        if ("CAPTURED".equalsIgnoreCase(snapshot.status())
                && (order.getStatus() != PaymentOrderStatus.CAPTURED || order.getBooking().getStatus() == BookingStatus.PENDING)) {
            if (snapshot.amountMinor() == order.getAmountMinor() && order.getCurrency().equalsIgnoreCase(snapshot.currency())) {
                String recEventId = "reconcile_cap_" + order.getProviderOrderId();
                if (providerEventRepository.findByProviderAndEventId(order.getProvider(), recEventId).isEmpty()) {
                    try {
                        deadlockRetryHelper.executeWithDeadlockRetry(() ->
                                requiresNewTx.execute(tx -> processVerifiedEventInTx(
                                        order.getProvider(),
                                        recEventId,
                                        "payment.captured",
                                        order.getProviderOrderId(),
                                        snapshot.providerPaymentId(),
                                        snapshot.amountMinor(),
                                        snapshot.currency(),
                                        null,
                                        ReservationHoldService.sha256Hex(recEventId),
                                        compensationRef))
                        );
                    } catch (DataIntegrityViolationException ignored) {}
                }
            }
        } else if ("FAILED".equalsIgnoreCase(snapshot.status()) && order.getStatus() != PaymentOrderStatus.FAILED) {
            String recFailId = "reconcile_fail_" + order.getProviderOrderId();
            if (providerEventRepository.findByProviderAndEventId(order.getProvider(), recFailId).isEmpty()) {
                try {
                    deadlockRetryHelper.executeWithDeadlockRetry(() ->
                            requiresNewTx.execute(tx -> processVerifiedEventInTx(
                                    order.getProvider(),
                                    recFailId,
                                    "payment.failed",
                                    order.getProviderOrderId(),
                                    snapshot.providerPaymentId(),
                                    order.getAmountMinor(),
                                    order.getCurrency(),
                                    snapshot.failureReason(),
                                    ReservationHoldService.sha256Hex(recFailId),
                                    compensationRef))
                    );
                } catch (DataIntegrityViolationException ignored) {}
            }
        } else if (!order.getExpiresAt().isAfter(railwayTimeSupport.nowInstant())
                && (order.getStatus() == PaymentOrderStatus.INITIATED || order.getStatus() == PaymentOrderStatus.PENDING)) {
            requiresNewTx.executeWithoutResult(tx -> {
                Instant now = railwayTimeSupport.nowInstant();
                PaymentOrder locked = paymentOrderRepository.findWithLockByOrderId(orderId).orElse(null);
                if (locked != null && (locked.getStatus() == PaymentOrderStatus.INITIATED || locked.getStatus() == PaymentOrderStatus.PENDING)) {
                    locked.setStatus(PaymentOrderStatus.EXPIRED);
                    locked.setFailureReason("Payment order expired before provider capture");
                    locked.setUpdatedAt(now);
                    paymentOrderRepository.save(locked);

                    Booking lockedBooking = bookingRepository.findWithLockById(locked.getBooking().getId()).orElse(null);
                    if (lockedBooking != null && lockedBooking.getStatus() == BookingStatus.PENDING) {
                        lockedBooking.setStatus(BookingStatus.EXPIRED);
                        for (Passenger p : lockedBooking.getPassengers()) {
                            p.setStatus(BookingStatus.EXPIRED);
                        }
                        bookingRepository.save(lockedBooking);
                        releaseHoldIfActive(lockedBooking.getHoldId(), now);
                    }
                }
            });
        } else if ("PENDING".equalsIgnoreCase(snapshot.status()) && order.getStatus() == PaymentOrderStatus.INITIATED) {
            requiresNewTx.executeWithoutResult(tx -> {
                PaymentOrder locked = paymentOrderRepository.findWithLockByOrderId(orderId).orElse(null);
                if (locked != null && locked.getStatus() == PaymentOrderStatus.INITIATED) {
                    locked.setStatus(PaymentOrderStatus.PENDING);
                    locked.setUpdatedAt(railwayTimeSupport.nowInstant());
                    paymentOrderRepository.save(locked);
                }
            });
        }

        if (compensationRef.refundDbId != null) {
            executeCompensatingRefundExternal(compensationRef);
        }

        PaymentOrder finalOrder = paymentOrderRepository.findByOrderId(orderId).orElseThrow();
        return toOrderResponse(finalOrder, finalOrder.getBooking().getStatus(), null, null);
    }

    @Transactional(readOnly = true)
    public List<PaymentDto.ReconciliationExceptionResponse> listReconciliationExceptions(ReconciliationStatus statusFilter) {
        List<AdminReconciliationException> list = statusFilter != null
                ? exceptionRepository.findByStatusOrderByCreatedAtDesc(statusFilter)
                : exceptionRepository.findAllByOrderByCreatedAtDesc();
        return list.stream().map(this::toExceptionResponse).toList();
    }

    @Transactional
    public PaymentDto.ReconciliationExceptionResponse resolveReconciliationException(Long exceptionId, Long adminUserId) {
        AdminReconciliationException ex = exceptionRepository.findById(exceptionId)
                .orElseThrow(() -> new ResourceNotFoundException("Reconciliation exception not found: " + exceptionId));
        Instant now = railwayTimeSupport.nowInstant();
        ex.setStatus(ReconciliationStatus.RESOLVED);
        ex.setResolvedByUserId(adminUserId);
        ex.setResolvedAt(now);
        AdminReconciliationException saved = exceptionRepository.save(ex);

        auditEventRepository.save(BookingAuditEvent.builder()
                .actorUserId(adminUserId)
                .entityType("RECONCILIATION_EXCEPTION")
                .entityRef(String.valueOf(exceptionId))
                .fromState(ReconciliationStatus.OPEN.name())
                .toState(ReconciliationStatus.RESOLVED.name())
                .summary("Admin resolved reconciliation exception #" + exceptionId + " (" + ex.getExceptionType() + ")")
                .createdAt(now)
                .build());

        return toExceptionResponse(saved);
    }

    public PaymentDto.RefundRecordResponse retryFailedRefund(String refundId, Long adminUserId) {
        Refund existing = refundRepository.findByRefundId(refundId)
                .orElseThrow(() -> new ResourceNotFoundException("Refund not found: " + refundId));
        if (existing.getStatus() != RefundStatus.FAILED && existing.getStatus() != RefundStatus.REQUESTED) {
            throw new BadRequestException("Refund " + refundId + " is already in status " + existing.getStatus());
        }

        String providerPaymentRef = existing.getBooking().getPnr();
        if (existing.getPaymentOrderId() != null) {
            Optional<PaymentOrder> orderOpt = paymentOrderRepository.findById(existing.getPaymentOrderId());
            if (orderOpt.isPresent() && orderOpt.get().getProviderPaymentId() != null) {
                providerPaymentRef = orderOpt.get().getProviderPaymentId();
            }
        }

        PaymentGateway gateway = gatewayRegistry.getByProvider(existing.getProvider());
        PaymentGateway.ProviderRefundResult result = gateway.initiateRefund(
                providerPaymentRef, existing.getAmountMinor(), existing.getRefundId());

        Refund updated = requiresNewTx.execute(tx -> {
            Instant now = railwayTimeSupport.nowInstant();
            LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();
            Refund locked = refundRepository.findWithLockByRefundId(refundId)
                    .orElseThrow(() -> new ResourceNotFoundException("Refund not found: " + refundId));
            if (result.succeeded()) {
                locked.setStatus(RefundStatus.SUCCEEDED);
                locked.setProviderRefundId(result.providerRefundId());
                locked.setFailureReason(null);
                locked.setCompletedAt(now);
                refundRepository.save(locked);

                if (locked.getAmountMinor() > 0) {
                    paymentRepository.save(Payment.builder()
                            .booking(locked.getBooking())
                            .transactionId(locked.getRefundId())
                            .amount(FareService.minorToMajorDouble(locked.getAmountMinor()))
                            .paymentMethod(locked.getPaymentMethod())
                            .status(PaymentStatus.REFUNDED)
                            .paymentReference(result.providerRefundId() != null ? result.providerRefundId() : locked.getRefundId())
                            .createdAt(nowLocal)
                            .build());
                }

                List<AdminReconciliationException> openExceptions = exceptionRepository.findByStatusOrderByCreatedAtDesc(ReconciliationStatus.OPEN);
                for (AdminReconciliationException ex : openExceptions) {
                    if (refundId.equals(ex.getRefundId())) {
                        ex.setStatus(ReconciliationStatus.RESOLVED);
                        ex.setResolvedByUserId(adminUserId);
                        ex.setResolvedAt(now);
                        ex.setDetails(ex.getDetails() + " | Retried and SUCCEEDED (" + result.providerRefundId() + ")");
                        exceptionRepository.save(ex);
                    }
                }
            } else {
                locked.setStatus(RefundStatus.FAILED);
                locked.setFailureReason(result.failureReason());
                refundRepository.save(locked);
            }

            auditEventRepository.save(BookingAuditEvent.builder()
                    .actorUserId(adminUserId)
                    .entityType("REFUND")
                    .entityRef(refundId)
                    .fromState(RefundStatus.FAILED.name())
                    .toState(locked.getStatus().name())
                    .summary("Admin retried refund " + refundId + " -> " + locked.getStatus())
                    .createdAt(now)
                    .build());

            return locked;
        });

        return toRefundResponse(updated);
    }

    private PaymentDto.RefundRecordResponse toRefundResponse(Refund r) {
        return PaymentDto.RefundRecordResponse.builder()
                .refundId(r.getRefundId())
                .pnr(r.getBooking().getPnr())
                .amountMinor(r.getAmountMinor())
                .amount(FareService.minorToMajorDouble(r.getAmountMinor()))
                .feeMinor(r.getFeeMinor())
                .fee(FareService.minorToMajorDouble(r.getFeeMinor()))
                .currency(r.getCurrency())
                .paymentMethod(r.getPaymentMethod())
                .provider(r.getProvider())
                .providerRefundId(r.getProviderRefundId())
                .status(r.getStatus())
                .policyVersion(r.getPolicyVersion())
                .reason(r.getReason())
                .failureReason(r.getFailureReason())
                .createdAt(r.getCreatedAt())
                .completedAt(r.getCompletedAt())
                .build();
    }

    private PaymentDto.ReconciliationExceptionResponse toExceptionResponse(AdminReconciliationException ex) {
        return PaymentDto.ReconciliationExceptionResponse.builder()
                .id(ex.getId())
                .exceptionType(ex.getExceptionType())
                .bookingId(ex.getBookingId())
                .pnr(ex.getPnr())
                .paymentOrderId(ex.getPaymentOrderId())
                .refundId(ex.getRefundId())
                .amountMinor(ex.getAmountMinor())
                .amount(FareService.minorToMajorDouble(ex.getAmountMinor()))
                .details(ex.getDetails())
                .status(ex.getStatus())
                .createdAt(ex.getCreatedAt())
                .resolvedAt(ex.getResolvedAt())
                .build();
    }

    /**
     * Controlled dev/test sandbox helper that transitions the MockPaymentGateway state
     * and dispatches an HMAC-signed raw webhook through the exact production verification pipeline.
     */
    public PaymentDto.PaymentOrderResponse simulateSandboxWebhookOutcome(
            String orderId,
            PaymentDto.SandboxSimulateRequest request,
            Long userId) {

        PaymentOrder order = paymentOrderRepository.findByOrderIdAndOwnerUserId(orderId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment order not found: " + orderId));
        if (!"MOCK".equalsIgnoreCase(order.getProvider())) {
            throw new BadRequestException("Sandbox simulation endpoint is only valid for MOCK provider orders");
        }

        String outcome = request.getOutcome().trim().toUpperCase();
        PaymentGateway.ProviderOrderSnapshot snap = mockPaymentGateway.simulateProviderOutcome(
                order.getProviderOrderId(), outcome, request.getFailureReason());

        if ("PENDING".equals(outcome)) {
            requiresNewTx.executeWithoutResult(tx -> {
                PaymentOrder locked = paymentOrderRepository.findWithLockByOrderId(orderId).orElse(null);
                if (locked != null && locked.getStatus() == PaymentOrderStatus.INITIATED) {
                    locked.setStatus(PaymentOrderStatus.PENDING);
                    locked.setUpdatedAt(railwayTimeSupport.nowInstant());
                    paymentOrderRepository.save(locked);
                }
            });
            PaymentOrder refreshed = paymentOrderRepository.findByOrderId(orderId).orElseThrow();
            return toOrderResponse(refreshed, refreshed.getBooking().getStatus(), null, null);
        }

        String eventType = "CAPTURED".equals(outcome) ? "payment.captured" : "payment.failed";
        Map<String, Object> webhookBody = new LinkedHashMap<>();
        webhookBody.put("eventId", "evt_mock_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        webhookBody.put("eventType", eventType);
        webhookBody.put("providerOrderId", snap.providerOrderId());
        webhookBody.put("providerPaymentId", snap.providerPaymentId() != null ? snap.providerPaymentId() : "pay_fail_mock");
        webhookBody.put("amountMinor", snap.amountMinor());
        webhookBody.put("currency", snap.currency());
        if (snap.failureReason() != null) {
            webhookBody.put("failureReason", snap.failureReason());
        }

        byte[] rawBytes;
        try {
            rawBytes = objectMapper.writeValueAsBytes(webhookBody);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize mock webhook payload", ex);
        }

        String signature = mockPaymentGateway.signWebhookPayload(rawBytes);
        processWebhook("MOCK", rawBytes, signature);

        PaymentOrder refreshed = paymentOrderRepository.findByOrderId(orderId).orElseThrow();
        return toOrderResponse(refreshed, refreshed.getBooking().getStatus(), null, null);
    }

    private PaymentDto.WebhookAckResponse processVerifiedEventInTx(
            String provider,
            String eventId,
            String eventType,
            String providerOrderId,
            String providerPaymentId,
            long amountMinor,
            String currency,
            String failureReason,
            String payloadHash,
            LateCaptureCompensationNeeded compensationRef) {

        Optional<PaymentProviderEvent> dupCheck = providerEventRepository.findByProviderAndEventId(provider, eventId);
        if (dupCheck.isPresent()) {
            PaymentOrder existing = paymentOrderRepository.findByProviderOrderId(providerOrderId).orElse(null);
            return PaymentDto.WebhookAckResponse.builder()
                    .accepted(true).duplicate(true).outcome("DUPLICATE_IGNORED")
                    .orderId(existing != null ? existing.getOrderId() : null)
                    .orderStatus(existing != null ? existing.getStatus() : null)
                    .bookingStatus(existing != null ? existing.getBooking().getStatus() : null)
                    .build();
        }

        // Canonical lock order: TrainSchedule FIRST -> PaymentOrder -> Booking -> Hold / Legs / Queue
        PaymentOrder preLookupOrder = paymentOrderRepository.findByProviderOrderId(providerOrderId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment order not found for providerOrderId: " + providerOrderId));
        TrainSchedule lockedSchedule = trainScheduleRepository.findWithLockById(preLookupOrder.getBooking().getTrainSchedule().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found for order: " + preLookupOrder.getOrderId()));

        PaymentOrder order = paymentOrderRepository.findWithLockByProviderOrderId(providerOrderId)
                .orElseThrow(() -> new ResourceNotFoundException("Payment order not found for providerOrderId: " + providerOrderId));

        if (!order.getProvider().equalsIgnoreCase(provider)) {
            recordProviderEvent(provider, eventId, eventType, providerOrderId, providerPaymentId,
                    amountMinor, currency, true, "PROVIDER_MISMATCH_REJECTED", payloadHash);
            throw new BadRequestException("Webhook provider mismatch");
        }
        if (!order.getCurrency().equalsIgnoreCase(currency)) {
            recordProviderEvent(provider, eventId, eventType, providerOrderId, providerPaymentId,
                    amountMinor, currency, true, "CURRENCY_MISMATCH_REJECTED", payloadHash);
            throw new BadRequestException("Webhook currency mismatch");
        }

        Booking booking = bookingRepository.findWithLockById(order.getBooking().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found for order: " + order.getOrderId()));

        Instant nowInstant = railwayTimeSupport.nowInstant();
        LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();
        String outcome;

        if ("payment.failed".equalsIgnoreCase(eventType)) {
            if (order.getStatus() == PaymentOrderStatus.CAPTURED || booking.getStatus() == BookingStatus.CONFIRMED) {
                // Out-of-order late failure after capture: ignore safely
                outcome = "OUT_OF_ORDER_FAILURE_IGNORED";
            } else {
                order.setStatus(PaymentOrderStatus.FAILED);
                order.setFailureReason(failureReason != null ? failureReason : "Payment failed at provider");
                order.setProviderPaymentId(providerPaymentId);
                order.setUpdatedAt(nowInstant);
                paymentOrderRepository.save(order);

                if (booking.getStatus() == BookingStatus.PENDING) {
                    booking.setStatus(BookingStatus.EXPIRED);
                    for (Passenger p : booking.getPassengers()) {
                        p.setStatus(BookingStatus.EXPIRED);
                        p.setReservationStatus(ReservationStatus.EXPIRED);
                    }
                    bookingRepository.save(booking);
                }

                releaseHoldIfActive(booking.getHoldId(), nowInstant);
                reservationQueueService.expirePendingQueueEntriesForBookingLocked(booking, nowInstant);

                paymentRepository.save(Payment.builder()
                        .booking(booking)
                        .transactionId("FAIL_" + order.getOrderId() + "_" + System.nanoTime() % 100000)
                        .amount(FareService.minorToMajorDouble(order.getAmountMinor()))
                        .paymentMethod(order.getPaymentMethod())
                        .status(PaymentStatus.FAILED)
                        .paymentReference(providerPaymentId != null ? providerPaymentId : order.getProviderOrderId())
                        .createdAt(nowLocal)
                        .build());

                auditEventRepository.save(BookingAuditEvent.builder()
                        .actorUserId(order.getOwnerUserId())
                        .entityType("BOOKING")
                        .entityRef(booking.getPnr())
                        .fromState(BookingStatus.PENDING.name())
                        .toState(booking.getStatus().name())
                        .summary("Payment failed for order " + order.getOrderId() + "; hold & queue entries released")
                        .createdAt(nowInstant)
                        .build());

                outcome = "FAILED_HOLD_RELEASED";
            }
        } else if ("payment.captured".equalsIgnoreCase(eventType)) {
            if (amountMinor != order.getAmountMinor()) {
                recordProviderEvent(provider, eventId, eventType, providerOrderId, providerPaymentId,
                        amountMinor, currency, true, "AMOUNT_MISMATCH_REJECTED", payloadHash);
                throw new BadRequestException("Captured amount (" + amountMinor + ") does not match order (" + order.getAmountMinor() + ")");
            }

            if (order.getStatus() == PaymentOrderStatus.CAPTURED && booking.getStatus() == BookingStatus.CONFIRMED) {
                outcome = "ALREADY_CONFIRMED_IDEMPOTENT";
            } else {
                List<QueueEntry> pendingQueueEntries = queueEntryRepository.findWithLockByBooking(booking);
                boolean hasHeldSeats = booking.getHoldId() != null;
                boolean hasQueuedEntries = !pendingQueueEntries.isEmpty();

                ReservationHold hold = hasHeldSeats
                        ? reservationHoldRepository.findWithLockByHoldId(booking.getHoldId()).orElse(null)
                        : null;

                boolean holdValidForConfirmation = true;
                List<SeatLegInventory> heldLegs = List.of();
                if (hasHeldSeats) {
                    holdValidForConfirmation = hold != null
                            && (hold.getStatus() == HoldStatus.ACTIVE || hold.getStatus() == HoldStatus.CONFIRMED)
                            && (hold.getStatus() == HoldStatus.CONFIRMED || hold.getExpiresAt().isAfter(nowInstant))
                            && booking.getStatus() == BookingStatus.PENDING;

                    if (holdValidForConfirmation) {
                        List<Long> seatIds = hold.getItems().stream()
                                .map(i -> i.getSeat().getId())
                                .distinct().sorted().toList();
                        heldLegs = seatLegInventoryRepository.findWithLockByScheduleAndSeatIdsAndLegRange(
                                hold.getTrainSchedule(), seatIds, hold.getFromStopNumber(), hold.getToStopNumber());
                        int expected = seatIds.size() * (hold.getToStopNumber() - hold.getFromStopNumber());
                        if (heldLegs.size() != expected || heldLegs.stream().anyMatch(leg ->
                                leg.getStatus() != SeatLegStatus.HELD || !Objects.equals(leg.getHoldId(), hold.getHoldId()))) {
                            holdValidForConfirmation = false;
                        }
                    }
                }

                order.setStatus(PaymentOrderStatus.CAPTURED);
                order.setProviderPaymentId(providerPaymentId);
                order.setCapturedAt(order.getCapturedAt() != null ? order.getCapturedAt() : nowInstant);
                order.setUpdatedAt(nowInstant);
                paymentOrderRepository.save(order);

                boolean canConfirmBooking = booking.getStatus() == BookingStatus.PENDING
                        && (!hasHeldSeats || holdValidForConfirmation)
                        && (hasHeldSeats || hasQueuedEntries);

                if (canConfirmBooking && Boolean.TRUE.equals(lockedSchedule.getChartPrepared()) && !hasHeldSeats) {
                    canConfirmBooking = false;
                }

                if (canConfirmBooking) {
                    if (hold != null) {
                        for (Passenger p : booking.getPassengers()) {
                            if (p.getSeatId() != null) {
                                p.setStatus(BookingStatus.CONFIRMED);
                                p.setReservationStatus(ReservationStatus.CNF);
                            }
                        }
                        hold.setStatus(HoldStatus.CONFIRMED);
                        hold.setConfirmedBookingId(booking.getId());
                        hold.setUpdatedAt(nowInstant);
                        reservationHoldRepository.save(hold);

                        for (SeatLegInventory leg : heldLegs) {
                            leg.setStatus(SeatLegStatus.BOOKED);
                            leg.setBooking(booking);
                            leg.setHoldId(null);
                            leg.setLockedUntil(null);
                            leg.setLockedByUserId(null);
                        }
                        seatLegInventoryRepository.saveAll(heldLegs);
                    }

                    ReservationQueueService.QueueActivationOutcome qOutcome = hasQueuedEntries
                            ? reservationQueueService.activateQueueEntriesOnPaymentCaptureLocked(lockedSchedule, booking, nowInstant)
                            : new ReservationQueueService.QueueActivationOutcome(0, 0, 0, 0);

                    boolean anyConfirmedPax = booking.getPassengers().stream()
                            .anyMatch(p -> p.getStatus() == BookingStatus.CONFIRMED);

                    if (!anyConfirmedPax && qOutcome.overflowExpired() > 0) {
                        // Queue overflowed or chart prepared before capture completed -> auto-compensate
                        booking.setStatus(BookingStatus.EXPIRED);
                        bookingRepository.save(booking);
                        outcome = recordLateCaptureCompensatingRefund(order, booking, providerPaymentId, nowInstant, nowLocal, compensationRef);
                    } else {
                        booking.setStatus(BookingStatus.CONFIRMED);
                        bookingRepository.save(booking);

                        String txnId = providerPaymentId != null && !providerPaymentId.isBlank()
                                ? providerPaymentId
                                : "TXN_" + order.getOrderId();
                        if (paymentRepository.findByTransactionId(txnId).isEmpty()) {
                            paymentRepository.save(Payment.builder()
                                    .booking(booking)
                                    .transactionId(txnId)
                                    .amount(FareService.minorToMajorDouble(order.getAmountMinor()))
                                    .paymentMethod(order.getPaymentMethod())
                                    .status(PaymentStatus.SUCCESS)
                                    .paymentReference(order.getProviderOrderId())
                                    .createdAt(nowLocal)
                                    .build());
                        }

                        auditEventRepository.save(BookingAuditEvent.builder()
                                .actorUserId(order.getOwnerUserId())
                                .entityType("BOOKING")
                                .entityRef(booking.getPnr())
                                .fromState(BookingStatus.PENDING.name())
                                .toState(BookingStatus.CONFIRMED.name())
                                .summary("Confirmed booking PNR " + booking.getPnr() + " via verified " + provider
                                        + " capture (queued RAC=" + qOutcome.queuedRac() + ", WL=" + qOutcome.queuedWl()
                                        + ", promotedCNF=" + qOutcome.promotedCnf() + ")")
                                .createdAt(nowInstant)
                                .build());

                        notificationOutboxService.enqueue(
                                booking.getUser(),
                                booking,
                                NotificationType.BOOKING_CONFIRMED,
                                "Ticket Confirmed: PNR " + booking.getPnr(),
                                "Your payment of ₹" + Math.round(booking.getTotalAmount()) + " was verified and ticket PNR "
                                        + booking.getPnr() + " is booked ("
                                        + (hasQueuedEntries ? "check trip card for live RAC/WL/CNF status" : "CONFIRMED") + ")."
                        );

                        outcome = "CONFIRMED";
                    }
                } else {
                    // LATE CAPTURE AFTER HOLD EXPIRED: compensate via automatic refund & admin exception queue; never steal seat!
                    reservationQueueService.expirePendingQueueEntriesForBookingLocked(booking, nowInstant);
                    outcome = recordLateCaptureCompensatingRefund(order, booking, providerPaymentId, nowInstant, nowLocal, compensationRef);
                }
            }
        } else {
            outcome = "EVENT_RECORDED_" + eventType.toUpperCase();
        }

        recordProviderEvent(provider, eventId, eventType, providerOrderId, providerPaymentId,
                amountMinor >= 0 ? amountMinor : null, currency, true, outcome, payloadHash);

        return PaymentDto.WebhookAckResponse.builder()
                .accepted(true)
                .duplicate(false)
                .outcome(outcome)
                .orderId(order.getOrderId())
                .orderStatus(order.getStatus())
                .bookingStatus(booking.getStatus())
                .build();
    }

    private void executeCompensatingRefundExternal(LateCaptureCompensationNeeded ref) {
        PaymentGateway gateway = gatewayRegistry.getByProvider(ref.provider);
        PaymentGateway.ProviderRefundResult result = gateway.initiateRefund(
                ref.providerPaymentId != null ? ref.providerPaymentId : ref.orderId,
                ref.amountMinor,
                "late-comp-" + ref.orderId
        );

        requiresNewTx.executeWithoutResult(tx -> {
            Instant now = railwayTimeSupport.nowInstant();
            Refund r = refundRepository.findById(ref.refundDbId).orElse(null);
            if (r == null) return;
            if (result.succeeded()) {
                r.setStatus(RefundStatus.SUCCEEDED);
                r.setProviderRefundId(result.providerRefundId());
                r.setCompletedAt(now);
            } else {
                r.setStatus(RefundStatus.FAILED);
                r.setFailureReason(result.failureReason());
            }
            refundRepository.save(r);

            exceptionRepository.save(AdminReconciliationException.builder()
                    .exceptionType(result.succeeded() ? "LATE_CAPTURE_COMPENSATED" : "LATE_CAPTURE_REFUND_FAILED")
                    .bookingId(ref.bookingId)
                    .pnr(ref.bookingPnr)
                    .paymentOrderId(ref.orderId)
                    .refundId(ref.refundId)
                    .amountMinor(ref.amountMinor)
                    .details("Late payment captured after hold expiration for PNR " + ref.bookingPnr
                            + (result.succeeded() ? "; automatic refund " + ref.refundId + " succeeded."
                            : "; automatic refund FAILED: " + result.failureReason()))
                    .status(result.succeeded() ? ReconciliationStatus.RESOLVED : ReconciliationStatus.OPEN)
                    .createdAt(now)
                    .resolvedAt(result.succeeded() ? now : null)
                    .build());

            Booking b = bookingRepository.findById(ref.bookingId).orElse(null);
            if (b != null) {
                notificationOutboxService.enqueue(
                        b.getUser(),
                        b,
                        NotificationType.REFUND_PROCESSED,
                        "Late Payment Auto-Refunded: PNR " + ref.bookingPnr,
                        "Your payment arrived after the seat hold expired for PNR " + ref.bookingPnr
                                + ". Seats were not double-allocated and a full refund has been initiated."
                );
            }
        });
    }

    @Scheduled(fixedRate = 60000)
    public void sweepPendingOrdersAndExpireAbandonedBookings() {
        List<PaymentOrder> openOrders = paymentOrderRepository.findByStatusIn(
                List.of(PaymentOrderStatus.INITIATED, PaymentOrderStatus.PENDING));
        Instant now = railwayTimeSupport.nowInstant();
        for (PaymentOrder order : openOrders) {
            if (!order.getExpiresAt().isAfter(now)) {
                try {
                    reconcileOrder(order.getOrderId(), order.getOwnerUserId(), true);
                } catch (Exception ex) {
                    log.debug("Reconcile check skipped for {}: {}", order.getOrderId(), ex.getMessage());
                }
            }
        }
    }

    private void releaseHoldIfActive(String holdId, Instant now) {
        if (holdId == null || holdId.isBlank()) {
            return;
        }
        ReservationHold hold = reservationHoldRepository.findWithLockByHoldId(holdId).orElse(null);
        if (hold == null || hold.getStatus() != HoldStatus.ACTIVE) {
            return;
        }
        List<Long> seatIds = hold.getItems().stream().map(i -> i.getSeat().getId()).distinct().sorted().toList();
        if (!seatIds.isEmpty()) {
            List<SeatLegInventory> legs = seatLegInventoryRepository.findWithLockByScheduleAndSeatIdsAndLegRange(
                    hold.getTrainSchedule(), seatIds, hold.getFromStopNumber(), hold.getToStopNumber());
            for (SeatLegInventory leg : legs) {
                if (leg.getStatus() == SeatLegStatus.HELD && Objects.equals(leg.getHoldId(), hold.getHoldId())) {
                    leg.setStatus(SeatLegStatus.AVAILABLE);
                    leg.setLockedUntil(null);
                    leg.setLockedByUserId(null);
                    leg.setHoldId(null);
                }
            }
            seatLegInventoryRepository.saveAll(legs);
        }
        hold.setStatus(HoldStatus.RELEASED);
        hold.setUpdatedAt(now);
        reservationHoldRepository.save(hold);
    }

    private String recordLateCaptureCompensatingRefund(
            PaymentOrder order,
            Booking booking,
            String providerPaymentId,
            Instant nowInstant,
            LocalDateTime nowLocal,
            LateCaptureCompensationNeeded compensationRef) {
        if (booking.getStatus() == BookingStatus.PENDING) {
            booking.setStatus(BookingStatus.EXPIRED);
            for (Passenger p : booking.getPassengers()) {
                p.setStatus(BookingStatus.EXPIRED);
                p.setReservationStatus(ReservationStatus.EXPIRED);
            }
            bookingRepository.save(booking);
        }

        String txnId = providerPaymentId != null && !providerPaymentId.isBlank()
                ? providerPaymentId
                : "LATE_" + order.getOrderId();
        if (paymentRepository.findByTransactionId(txnId).isEmpty()) {
            paymentRepository.save(Payment.builder()
                    .booking(booking)
                    .transactionId(txnId)
                    .amount(FareService.minorToMajorDouble(order.getAmountMinor()))
                    .paymentMethod(order.getPaymentMethod())
                    .status(PaymentStatus.SUCCESS)
                    .paymentReference("LATE_CAPTURE:" + order.getProviderOrderId())
                    .createdAt(nowLocal)
                    .build());
        }

        long alreadyRefunded = refundRepository.sumNonFailedRefundMinorByPaymentOrderId(order.getId());
        if (alreadyRefunded + order.getAmountMinor() <= order.getAmountMinor()) {
            String refundId = "RFD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 18).toUpperCase();
            Refund compRefund = refundRepository.saveAndFlush(Refund.builder()
                    .refundId(refundId)
                    .booking(booking)
                    .paymentOrderId(order.getId())
                    .ownerUserId(order.getOwnerUserId())
                    .amountMinor(order.getAmountMinor())
                    .feeMinor(0L)
                    .currency(order.getCurrency())
                    .paymentMethod(order.getPaymentMethod())
                    .provider(order.getProvider())
                    .status(RefundStatus.REQUESTED)
                    .policyVersion(booking.getFarePolicyVersion())
                    .reason("Late payment capture after seat hold expired; auto-refund initiated")
                    .idempotencyKey("late-comp-" + order.getOrderId())
                    .createdAt(nowInstant)
                    .build());

            compensationRef.refundDbId = compRefund.getId();
            compensationRef.refundId = refundId;
            compensationRef.provider = order.getProvider();
            compensationRef.providerPaymentId = providerPaymentId;
            compensationRef.amountMinor = order.getAmountMinor();
            compensationRef.bookingPnr = booking.getPnr();
            compensationRef.bookingId = booking.getId();
            compensationRef.orderId = order.getOrderId();
        }

        auditEventRepository.save(BookingAuditEvent.builder()
                .actorUserId(order.getOwnerUserId())
                .entityType("PAYMENT_ORDER")
                .entityRef(order.getOrderId())
                .fromState(PaymentOrderStatus.INITIATED.name())
                .toState("LATE_CAPTURE_COMPENSATED")
                .summary("Late capture for expired hold/queue on PNR " + booking.getPnr() + "; seat protected, refund triggered")
                .createdAt(nowInstant)
                .build());

        return "LATE_CAPTURE_COMPENSATED";
    }

    private void recordProviderEventSafe(
            String provider, String eventId, String eventType, String providerOrderId,
            String providerPaymentId, Long amountMinor, String currency,
            boolean sigVerified, String outcome, String payloadHash) {
        requiresNewTx.executeWithoutResult(tx -> {
            if (providerEventRepository.findByProviderAndEventId(provider, eventId).isEmpty()) {
                recordProviderEvent(provider, eventId, eventType, providerOrderId, providerPaymentId,
                        amountMinor, currency, sigVerified, outcome, payloadHash);
            }
        });
    }

    private void recordProviderEvent(
            String provider, String eventId, String eventType, String providerOrderId,
            String providerPaymentId, Long amountMinor, String currency,
            boolean sigVerified, String outcome, String payloadHash) {
        providerEventRepository.saveAndFlush(PaymentProviderEvent.builder()
                .provider(provider)
                .eventId(eventId)
                .eventType(eventType)
                .providerOrderId(providerOrderId)
                .providerPaymentId(providerPaymentId)
                .amountMinor(amountMinor)
                .currency(currency)
                .signatureVerified(sigVerified)
                .processingOutcome(outcome)
                .payloadSha256(payloadHash)
                .receivedAt(railwayTimeSupport.nowInstant())
                .build());
    }

    private PaymentDto.PaymentOrderResponse toOrderResponse(
            PaymentOrder po,
            BookingStatus bookingStatus,
            String checkoutMode,
            String keyId) {
        return PaymentDto.PaymentOrderResponse.builder()
                .orderId(po.getOrderId())
                .pnr(po.getBooking().getPnr())
                .holdId(po.getHoldId())
                .provider(po.getProvider())
                .providerOrderId(po.getProviderOrderId())
                .providerPaymentId(po.getProviderPaymentId())
                .checkoutMode(checkoutMode != null ? checkoutMode : ("MOCK".equalsIgnoreCase(po.getProvider()) ? "SANDBOX_SIMULATED" : "RAZORPAY_HOSTED"))
                .providerKeyId(keyId)
                .amountMinor(po.getAmountMinor())
                .amount(FareService.minorToMajorDouble(po.getAmountMinor()))
                .currency(po.getCurrency())
                .paymentMethod(po.getPaymentMethod())
                .status(po.getStatus())
                .bookingStatus(bookingStatus)
                .expiresAt(po.getExpiresAt())
                .capturedAt(po.getCapturedAt())
                .failureReason(po.getFailureReason())
                .build();
    }

    private static class LateCaptureCompensationNeeded {
        Long refundDbId;
        String refundId;
        String provider;
        String providerPaymentId;
        long amountMinor;
        String bookingPnr;
        Long bookingId;
        String orderId;
    }
}
