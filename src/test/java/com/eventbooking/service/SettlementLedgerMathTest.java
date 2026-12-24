package com.eventbooking.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class SettlementLedgerMathTest {

    @Test
    void commissionIsBasisPointsRoundedHalfUp() {
        assertThat(SettlementLedger.commission(new BigDecimal("1000.00"), 200)).isEqualByComparingTo("20.00");
        assertThat(SettlementLedger.commission(new BigDecimal("299.00"), 200)).isEqualByComparingTo("5.98");
        assertThat(SettlementLedger.commission(new BigDecimal("99.00"), 250)).isEqualByComparingTo("2.48"); // 2.475
        assertThat(SettlementLedger.commission(new BigDecimal("500.00"), 0)).isEqualByComparingTo("0.00");
        assertThat(SettlementLedger.commission(new BigDecimal("1.00"), 200).scale()).isEqualTo(2);
    }
}
