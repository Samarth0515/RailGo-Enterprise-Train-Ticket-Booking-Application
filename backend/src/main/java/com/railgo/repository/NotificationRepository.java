package com.railgo.repository;

import com.railgo.entity.Notification;
import com.railgo.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;

@Repository
public interface NotificationRepository extends JpaRepository<Notification, Long> {
    List<Notification> findByUserOrderByCreatedAtDesc(User user);
    Optional<Notification> findByIdAndUserId(Long id, Long userId);
    long countByUserAndIsReadFalse(User user);
}
