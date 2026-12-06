package com.railgo.service;

import com.railgo.exception.BadRequestException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class PaymentGatewayRegistry {

    private final Map<String, PaymentGateway> gatewaysByProvider;

    @Value("${app.payment.provider:MOCK}")
    private String activeProvider;

    @Value("${app.payment.mode:mock}")
    private String paymentMode;

    public PaymentGatewayRegistry(List<PaymentGateway> gateways) {
        this.gatewaysByProvider = gateways.stream()
                .collect(Collectors.toMap(g -> g.getProviderCode().toUpperCase(), Function.identity()));
    }

    public PaymentGateway getActiveGateway() {
        String resolved = "mock".equalsIgnoreCase(paymentMode) ? "MOCK" : activeProvider.trim().toUpperCase();
        return getByProvider(resolved);
    }

    public PaymentGateway getByProvider(String providerCode) {
        if (providerCode == null || providerCode.isBlank()) {
            throw new BadRequestException("Payment provider is required");
        }
        PaymentGateway gw = gatewaysByProvider.get(providerCode.trim().toUpperCase());
        if (gw == null) {
            throw new BadRequestException("Unsupported payment provider: " + providerCode);
        }
        return gw;
    }
}
