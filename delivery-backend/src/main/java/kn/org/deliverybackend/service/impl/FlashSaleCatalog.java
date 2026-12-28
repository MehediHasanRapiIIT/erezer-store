package kn.org.deliverybackend.service.impl;

import kn.org.deliverybackend.entity.FlashSale;
import kn.org.deliverybackend.repository.FlashSaleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;

/**
 * Keeps {@link FlashSalePrices} up to date: at start, after every change to a sale, and each minute (so a sale's
 * price begins and ends on time even without a change).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class FlashSaleCatalog {

    private final FlashSaleRepository repository;

    @EventListener(ApplicationReadyEvent.class)
    public void atStart() {
        refresh();
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void everyMinute() {
        try {
            refresh();
        } catch (RuntimeException e) {
            log.warn("Flash sale prices not refreshed: {}", e.toString());
        }
    }

    /** After a sale is added, changed or deleted: its prices follow once the change is saved. */
    public void refreshAfterCommit() {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            refresh();
                        }
                    });
        } else {
            refresh();
        }
    }

    /** Reads the sales that are switched on and haven't ended; the window is checked again at each price. */
    @Transactional(readOnly = true)
    public void refresh() {
        LocalDateTime now = LocalDateTime.now();
        List<FlashSalePrices.Sale> running = repository.findActive().stream()
                .filter(f -> f.getEndsAt() != null && now.isBefore(f.getEndsAt()))
                .map(FlashSaleCatalog::toSale)
                .toList();
        FlashSalePrices.install(running);
    }

    private static FlashSalePrices.Sale toSale(FlashSale f) {
        return new FlashSalePrices.Sale(new HashSet<>(f.getProductIds()), "FLAT".equalsIgnoreCase(f.getDiscountType()),
                f.getDiscountValue(), f.getStartsAt(), f.getEndsAt());
    }
}
