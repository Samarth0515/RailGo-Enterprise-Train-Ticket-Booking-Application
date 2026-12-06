package com.railgo.repository;

import com.railgo.entity.BookingIdempotencyRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface BookingIdempotencyRecordRepository extends JpaRepository<BookingIdempotencyRecord, Long> {

    Optional<BookingIdempotencyRecord> findByActorUserIdAndOperationAndIdempotencyKey(
            Long actorUserId,
            String operation,
            String idempotencyKey
    );
}
