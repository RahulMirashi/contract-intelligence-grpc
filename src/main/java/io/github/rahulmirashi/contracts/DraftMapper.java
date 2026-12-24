package io.github.rahulmirashi.contracts;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.rahulmirashi.contracts.v1.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.*;
import java.util.*;

final class DraftMapper {
    static final List<String> FIELDS = List.of("partner_name", "revenue_share_percent",
            "currency", "start_date", "end_date", "payment_frequency");

    private DraftMapper() {}

    static ContractDraft map(ExtractedDocument document, JsonObject fields, String model) {
        var draft = ContractDraft.newBuilder().setModel(model);
        var terms = ContractTerms.newBuilder();
        for (String field : FIELDS) {
            var entry = fields.get(field);
            if (entry == null || !entry.isJsonObject()) continue;
            var obj = entry.getAsJsonObject();
            String quote = string(obj.get("quote"));
            String value = string(obj.get("value"));
            var page = obj.get("page");
            if (page == null || !page.toString().matches("[1-9][0-9]{0,2}")) continue;
            int number = page.getAsInt();
            if (number > document.getPagesCount() || value.isBlank() || quote.length() > 1000
                    || !document.getPages(number - 1).getText().contains(quote)
                    || !quote.contains(value)) continue;

            String target = field;
            switch (field) {
                case "partner_name" -> terms.setPartnerName(value.strip());
                case "revenue_share_percent" -> {
                    if (!value.matches("[0-9]{1,3}(?:[.][0-9]{1,2})?\\s*%")) continue;
                    String source = document.getPages(number - 1).getText();
                    // A suffix such as 5% inside 65% is not evidence for a 5% share.
                    var pattern = java.util.regex.Pattern.compile("(?<![0-9.,+-])"
                            + java.util.regex.Pattern.quote(value));
                    int start = source.indexOf(quote);
                    if (!pattern.matcher(source).region(start, start + quote.length())
                            .useTransparentBounds(true).find()) continue;
                    var percent = new BigDecimal(value.replace("%", "").strip());
                    terms.setRevenueShareBps(percent.movePointRight(2).intValueExact());
                    target = "revenue_share_bps";
                }
                case "currency" -> terms.setCurrency(value.toUpperCase(Locale.ROOT));
                case "start_date" -> terms.setStartDate(date(value));
                case "end_date" -> terms.setEndDate(date(value));
                case "payment_frequency" -> {
                    switch (value.toLowerCase(Locale.ROOT)) {
                        case "monthly" -> terms.setPaymentFrequency(PaymentFrequency.PAYMENT_FREQUENCY_MONTHLY);
                        case "quarterly" -> terms.setPaymentFrequency(PaymentFrequency.PAYMENT_FREQUENCY_QUARTERLY);
                        default -> { continue; }
                    }
                }
            }
            draft.addEvidence(FieldEvidence.newBuilder().setField(target).setPageNumber(number).setQuote(quote));
        }
        var proposed = terms.build();
        return draft.setProposedTerms(proposed).setValidation(TermsValidator.validate(proposed)).build();
    }

    private static String string(JsonElement item) {
        return item != null && item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()
                ? item.getAsString() : "";
    }

    private static String date(String text) {
        for (String format : List.of("d MMMM uuuu", "MMMM d, uuuu")) {
            try {
                return LocalDate.parse(text, DateTimeFormatter.ofPattern(format, Locale.ENGLISH)
                        .withResolverStyle(ResolverStyle.STRICT)).toString();
            } catch (DateTimeParseException ignored) {
                // Leave ISO dates and unrecognised formats for TermsValidator.
            }
        }
        return text;
    }
}
