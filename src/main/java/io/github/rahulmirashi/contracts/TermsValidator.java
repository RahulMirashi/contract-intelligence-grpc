package io.github.rahulmirashi.contracts;

import io.github.rahulmirashi.contracts.v1.ContractTerms;
import io.github.rahulmirashi.contracts.v1.PaymentFrequency;
import io.github.rahulmirashi.contracts.v1.ValidationResult;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Currency;

final class TermsValidator {
    private TermsValidator() {}

    static ValidationResult validate(ContractTerms terms) {
        var result = ValidationResult.newBuilder();
        if (terms.getPartnerName().isBlank()) {
            reject(result, "partner_name", "Provide a partner name.");
        }
        if (!terms.hasRevenueShareBps()) {
            reject(result, "revenue_share_bps", "Provide a revenue share.");
        } else if (terms.getRevenueShareBps() < 0 || terms.getRevenueShareBps() > 10_000) {
            reject(result, "revenue_share_bps", "Use 0 to 10000 basis points.");
        }
        if (!supportedCurrency(terms.getCurrency())) {
            reject(result, "currency", "Use a recognised uppercase currency code, for example USD.");
        }
        LocalDate start = date(terms.getStartDate(), "start_date", result);
        LocalDate end = date(terms.getEndDate(), "end_date", result);
        if (start != null && end != null && end.isBefore(start)) {
            reject(result, "end_date", "End date must be on or after the start date.");
        }
        var frequency = terms.getPaymentFrequency();
        if (frequency != PaymentFrequency.PAYMENT_FREQUENCY_MONTHLY
                && frequency != PaymentFrequency.PAYMENT_FREQUENCY_QUARTERLY) {
            reject(result, "payment_frequency", "Select monthly or quarterly.");
        }
        return result.setValid(result.getViolationsCount() == 0).build();
    }

    private static boolean supportedCurrency(String code) {
        try {
            return Currency.getInstance(code).getDefaultFractionDigits() >= 0;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static LocalDate date(String value, String field, ValidationResult.Builder result) {
        try {
            if (value.length() == 10) {
                LocalDate parsed = LocalDate.parse(value);
                if (parsed.getYear() > 0) {
                    return parsed;
                }
            }
        } catch (DateTimeParseException ignored) {
            // Report the field alongside the other invalid terms.
        }
        reject(result, field, "Provide a valid date in YYYY-MM-DD format.");
        return null;
    }

    private static void reject(ValidationResult.Builder result, String field, String message) {
        result.addViolationsBuilder().setField(field).setMessage(message);
    }
}
