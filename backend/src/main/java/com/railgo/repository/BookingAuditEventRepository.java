package com.railgo.repository;

import com.railgo.entity.BookingAuditEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface BookingAuditEventRepository extends JpaRepository<BookingAuditEvent, Long> {
    List<BookingAuditEvent> findByEntityRefOrderByCreatedAtAsc(String entityRef);
}
