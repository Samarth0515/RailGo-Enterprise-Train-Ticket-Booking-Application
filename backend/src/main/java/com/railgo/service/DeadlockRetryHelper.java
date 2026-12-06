package com.railgo.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Retries strictly recognized transient database deadlocks / lock-wait timeouts
 * outside the inner transaction boundary. Never retries business/validation/constraint conflicts.
 */
@Component
@Slf4j
public class DeadlockRetryHelper {

    private static final int MAX_ATTEMPTS = 3;

    public <T> T executeWithDeadlockRetry(Supplier<T> action) {
        int attempt = 0;
        while (true) {
            attempt++;
            try {
                return action.get();
            } catch (RuntimeException ex) {
                if (attempt >= MAX_ATTEMPTS || !isTransientDeadlock(ex)) {
                    throw ex;
                }
                log.warn("Transient DB lock/deadlock detected on attempt {}/{}: {}", attempt, MAX_ATTEMPTS, ex.getMessage());
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextInt(15, 45));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw ex;
                }
            }
        }
    }

    private boolean isTransientDeadlock(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof DeadlockLoserDataAccessException
                    || cursor instanceof CannotAcquireLockException
                    || cursor instanceof PessimisticLockingFailureException) {
                return true;
            }
            if (cursor instanceof SQLException sqlEx) {
                String state = sqlEx.getSQLState();
                int code = sqlEx.getErrorCode();
                if ("40001".equals(state) || code == 1213 || code == 1205) {
                    return true;
                }
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
