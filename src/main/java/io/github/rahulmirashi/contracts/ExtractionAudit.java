package io.github.rahulmirashi.contracts;

import com.google.gson.JsonObject;
import io.github.rahulmirashi.contracts.v1.ContractDraft;
import io.grpc.Status;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

// One instance per RPC. Never retain source text, model output or exception messages.
final class ExtractionAudit {
    final UUID id = UUID.randomUUID();
    final OffsetDateTime started = OffsetDateTime.now();
    private final long startNanos = System.nanoTime();
    final String model;
    final List<Attempt> attempts = new ArrayList<>();
    String outcome = "FAILED";
    Status.Code code = Status.Code.INTERNAL;
    Integer evidence, violations;

    ExtractionAudit(String model) {
        this.model = model;
    }

    long elapsedMillis() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    void completed(ContractDraft draft) {
        code = Status.Code.OK;
        outcome = draft.getValidation().getValid() ? "VALID" : "NEEDS_REVIEW";
        evidence = draft.getEvidenceCount();
        violations = draft.getValidation().getViolationsCount();
    }

    static final class Attempt {
        final long latency;
        final Integer status;
        Integer prompt, candidates, thinking, cached, total;

        Attempt(long start, Integer status) {
            latency = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            this.status = status;
        }

        void usage(JsonObject root) {
            if (root == null || !root.has("usageMetadata") || !root.get("usageMetadata").isJsonObject()) return;
            var usage = root.getAsJsonObject("usageMetadata");
            prompt = count(usage, "promptTokenCount", null);
            candidates = count(usage, "candidatesTokenCount", null);
            thinking = count(usage, "thoughtsTokenCount", 0);
            cached = count(usage, "cachedContentTokenCount", 0);
            total = count(usage, "totalTokenCount", null);
        }

        private static Integer count(JsonObject usage, String name, Integer absent) {
            if (!usage.has(name)) return absent;
            var value = usage.get(name);
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return null;
            String digits = value.getAsString();
            if (!digits.matches("[0-9]{1,10}")) return null;
            long number = Long.parseLong(digits);
            return number <= Integer.MAX_VALUE ? (int) number : null;
        }
    }
}
