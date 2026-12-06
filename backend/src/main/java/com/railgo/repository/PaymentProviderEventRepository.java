package com.railgo.repository;

import com.railgo.entity.PaymentProviderEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PaymentProviderEventRepository extends JpaRepository<PaymentProviderEvent, Long> {
    Optional<PaymentProviderEvent> findByProviderAndEventId(String provider, String eventId);
}
