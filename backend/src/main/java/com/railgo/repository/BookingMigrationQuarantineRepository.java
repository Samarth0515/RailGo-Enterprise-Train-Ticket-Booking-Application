package com.railgo.repository;

import com.railgo.entity.BookingMigrationQuarantine;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface BookingMigrationQuarantineRepository extends JpaRepository<BookingMigrationQuarantine, Long> {
    List<BookingMigrationQuarantine> findByPnr(String pnr);
}
