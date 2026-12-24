package io.github.rahulmirashi.contracts;

import io.github.rahulmirashi.contracts.v1.ContractTerms;
import io.github.rahulmirashi.contracts.v1.PaymentFrequency;
import io.github.rahulmirashi.contracts.v1.PaymentRequest;
import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class PaymentCalculatorTest {
    private static PaymentRequest request(String currency, int bps, String amount) {
        var terms = ContractTerms.newBuilder().setPartnerName("Demo")
                .setStartDate("2026-01-01").setEndDate("2026-12-31")
                .setPaymentFrequency(PaymentFrequency.PAYMENT_FREQUENCY_MONTHLY)
                .setCurrency(currency).setRevenueShareBps(bps);
        return PaymentRequest.newBuilder().setTerms(terms).setEligibleRevenue(amount).build();
    }

    @ParameterizedTest
    @CsvSource({
        "USD,6500,100000.00,65000.00,35000.00",
        "INR,0,9,0.00,9.00",
        "USD,10000,9.99,9.99,0.00",
        "USD,3333,0,0.00,0.00",
        "USD,5000,0.01,0.00,0.01",
        "USD,5000,0.03,0.02,0.01",
        "JPY,5000,101,50,51",
        "KWD,3333,10.001,3.333,6.668",
        "USD,10000,9007199254740993.01,9007199254740993.01,0.00"
    })
    void splitsExactly(String currency, int share, String amount, String partner, String platform) {
        var result = PaymentCalculator.calculate(request(currency, share, amount));
        assertEquals(currency, result.getCurrency());
        assertEquals(partner, result.getPartnerAmount());
        assertEquals(platform, result.getPlatformAmount());
        var sum = new BigDecimal(result.getPartnerAmount()).add(new BigDecimal(result.getPlatformAmount()));
        assertEquals(0, sum.compareTo(new BigDecimal(amount)));
        assertEquals(sum.toPlainString(), result.getEligibleRevenue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-1", "1.001", "1e9", "NaN", "1,000", " 1", "123456789012345678901234567890123"})
    void rejectsBadRevenue(String text) {
        assertThrows(IllegalArgumentException.class, () -> PaymentCalculator.calculate(request("USD", 100, text)));
    }

    @ParameterizedTest
    @CsvSource({"JPY,5000,1.1", "USD,10001,1", "XYZ,5000,1"})
    void rejectsInvalidInputs(String currency, int share, String text) {
        assertThrows(IllegalArgumentException.class, () -> PaymentCalculator.calculate(request(currency, share, text)));
    }
}
