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
