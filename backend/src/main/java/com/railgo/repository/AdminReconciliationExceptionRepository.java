package com.railgo.repository;

import com.railgo.entity.AdminReconciliationException;
import com.railgo.entity.ReconciliationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AdminReconciliationExceptionRepository extends JpaRepository<AdminReconciliationException, Long> {
    List<AdminReconciliationException> findAllByOrderByCreatedAtDesc();
    List<AdminReconciliationException> findByStatusOrderByCreatedAtDesc(ReconciliationStatus status);
    long countByStatus(ReconciliationStatus status);
}
