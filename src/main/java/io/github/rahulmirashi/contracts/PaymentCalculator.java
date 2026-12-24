package io.github.rahulmirashi.contracts;

import io.github.rahulmirashi.contracts.v1.PaymentEstimate;
import io.github.rahulmirashi.contracts.v1.PaymentRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.stream.Collectors;

final class PaymentCalculator {
    private PaymentCalculator() {}

    static PaymentEstimate calculate(PaymentRequest request) {
        var terms = request.getTerms();
        var validation = TermsValidator.validate(terms);
        if (!validation.getValid()) {
            throw new IllegalArgumentException(validation.getViolationsList().stream()
                    .map(v -> v.getField() + ": " + v.getMessage())
                    .collect(Collectors.joining(" ")));
        }

        int scale = Currency.getInstance(terms.getCurrency()).getDefaultFractionDigits();
        BigDecimal revenue = parseRevenue(request.getEligibleRevenue(), scale);
        BigDecimal share = BigDecimal.valueOf(terms.getRevenueShareBps(), 4);
        BigDecimal partner = revenue.multiply(share).setScale(scale, RoundingMode.HALF_EVEN);
        // Rounding both amounts independently could lose or create a minor unit.
        BigDecimal platform = revenue.subtract(partner);

        return PaymentEstimate.newBuilder()
                .setCurrency(terms.getCurrency())
                .setEligibleRevenue(revenue.toPlainString())
                .setPartnerAmount(partner.toPlainString())
                .setPlatformAmount(platform.toPlainString())
                .build();
    }

    private static BigDecimal parseRevenue(String text, int scale) {
        if (text.length() > 32 || !text.matches("[0-9]+(?:[.][0-9]+)?")) {
            throw new IllegalArgumentException(
                    "eligible_revenue: Use a non-negative plain decimal of at most 32 characters.");
        }
        BigDecimal amount = new BigDecimal(text);
        if (amount.scale() > scale) {
            throw new IllegalArgumentException("eligible_revenue: Maximum decimal places for this currency: " + scale);
        }
        return amount.setScale(scale, RoundingMode.UNNECESSARY);
    }
}
