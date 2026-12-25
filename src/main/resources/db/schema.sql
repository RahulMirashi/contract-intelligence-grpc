CREATE SCHEMA IF NOT EXISTS contracts;

CREATE TABLE IF NOT EXISTS contracts.contract_versions (
    contract_id uuid NOT NULL,
    version integer NOT NULL CHECK (version > 0),
    partner_name text NOT NULL CHECK (btrim(partner_name) <> ''),
    revenue_share_bps integer NOT NULL CHECK (revenue_share_bps BETWEEN 0 AND 10000),
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    start_date date NOT NULL,
    end_date date NOT NULL CHECK (end_date >= start_date),
    payment_frequency text NOT NULL CHECK (payment_frequency IN ('MONTHLY', 'QUARTERLY')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (contract_id, version)
);

CREATE TABLE IF NOT EXISTS contracts.reviews (
    contract_id uuid NOT NULL,
    version integer NOT NULL,
    decision text NOT NULL CHECK (decision IN ('APPROVED', 'REJECTED')),
    reviewer text NOT NULL CHECK (btrim(reviewer) <> ''),
    reviewed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (contract_id, version),
    FOREIGN KEY (contract_id, version) REFERENCES contracts.contract_versions(contract_id, version)
);

-- Optional comparison rates only. Adding a rate never changes provider billing.
CREATE TABLE IF NOT EXISTS contracts.ai_reference_rates (
    model text PRIMARY KEY,
    input_usd_per_million numeric(16, 8) NOT NULL CHECK (input_usd_per_million >= 0),
    output_usd_per_million numeric(16, 8) NOT NULL CHECK (output_usd_per_million >= 0)
);

CREATE TABLE IF NOT EXISTS contracts.extraction_audit (
    extraction_id uuid PRIMARY KEY,
    started_at timestamptz NOT NULL,
    model text,
    latency_ms bigint NOT NULL CHECK (latency_ms >= 0),
    attempt_count integer NOT NULL CHECK (attempt_count >= 0),
    retries integer GENERATED ALWAYS AS (greatest(attempt_count - 1, 0)) STORED,
    outcome text NOT NULL CHECK (outcome IN ('VALID', 'NEEDS_REVIEW', 'FAILED')),
    grpc_code text NOT NULL,
    evidence_count integer CHECK (evidence_count >= 0),
    violation_count integer CHECK (violation_count >= 0),
    estimated_free_tier_usd numeric(18, 12) NOT NULL DEFAULT 0 CHECK (estimated_free_tier_usd = 0),
    input_usd_per_million numeric(16, 8),
    output_usd_per_million numeric(16, 8)
);
CREATE INDEX IF NOT EXISTS extraction_audit_started ON contracts.extraction_audit (started_at DESC);

CREATE TABLE IF NOT EXISTS contracts.gemini_attempts (
    extraction_id uuid NOT NULL REFERENCES contracts.extraction_audit(extraction_id),
    attempt_no integer NOT NULL CHECK (attempt_no > 0),
    latency_ms bigint NOT NULL CHECK (latency_ms >= 0),
    http_status integer CHECK (http_status BETWEEN 100 AND 599),
    prompt_tokens integer CHECK (prompt_tokens >= 0),
    candidate_tokens integer CHECK (candidate_tokens >= 0),
    thinking_tokens integer CHECK (thinking_tokens >= 0),
    cached_tokens integer CHECK (cached_tokens >= 0),
    total_tokens integer CHECK (total_tokens >= 0),
    PRIMARY KEY (extraction_id, attempt_no)
);

-- Avoid treating missing usage as zero or adding cached tokens twice.
CREATE OR REPLACE VIEW contracts.extraction_usage AS
SELECT a.*, u.prompt_tokens, u.candidate_tokens, u.thinking_tokens, u.cached_tokens, u.total_tokens,
       CASE WHEN a.attempt_count = 0 THEN 0
            WHEN u.priced_attempts = a.attempt_count THEN
                (u.prompt_tokens * a.input_usd_per_million +
                 (u.candidate_tokens + u.thinking_tokens) * a.output_usd_per_million) * 0.000001
       END AS estimated_reference_usd, u.attempts_with_totals
FROM contracts.extraction_audit a
CROSS JOIN LATERAL (
    SELECT sum(prompt_tokens) AS prompt_tokens, sum(candidate_tokens) AS candidate_tokens,
           sum(thinking_tokens) AS thinking_tokens, sum(cached_tokens) AS cached_tokens,
           sum(total_tokens) AS total_tokens, count(total_tokens) AS attempts_with_totals,
           count(*) FILTER (WHERE total_tokens = prompt_tokens::bigint + candidate_tokens + thinking_tokens
                            AND cached_tokens = 0) AS priced_attempts
    FROM contracts.gemini_attempts g WHERE g.extraction_id = a.extraction_id
) u;
