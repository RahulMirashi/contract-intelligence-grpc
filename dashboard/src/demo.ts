import type {
  Decision,
  Draft,
  Page,
  Stored,
  Summary,
  Terms,
  Usage,
  Workspace,
} from "./api";

export const publicDemo =
  document.querySelector<HTMLMetaElement>('meta[name="contractiq-mode"]')
    ?.content === "public-demo";
export const demo = publicDemo || new URLSearchParams(location.search).has("demo");
const day = 86400000;
const now = Date.now();
const ago = (days: number) => new Date(now - days * day).toISOString();
const year = new Date(now).getUTCFullYear();
const partners: [string, number, string, Decision][] = [
  ["Aurora Music", 6525, "USD", "PENDING"],
  ["BluePeak Studios", 7200, "EUR", "APPROVED"],
  ["Northstar Publishing", 6000, "GBP", "APPROVED"],
  ["EchoWave Media", 6800, "USD", "REJECTED"],
  ["Horizon Digital", 5500, "EUR", "PENDING"],
  ["Atlas Records", 7500, "USD", "APPROVED"],
  ["Juniper Audio", 6250, "CAD", "APPROVED"],
  ["Cedar House Films", 5000, "GBP", "PENDING"],
  ["Seabird Editions", 7000, "EUR", "APPROVED"],
  ["Cobalt Sound", 5800, "USD", "APPROVED"],
  ["Fieldstone Arts", 6000, "EUR", "REJECTED"],
  ["Lumen Pictures", 6750, "USD", "APPROVED"],
];
const versions = new Map<string, Stored[]>();
const logs: Usage[] = [];
function record(
  contractId: string,
  version: number,
  terms: Terms,
  decision: Decision,
  createdAt: string,
): Stored {
  return {
    key: { contractId, version },
    terms,
    decision,
    createdAt,
    reviewer: decision === "PENDING" ? "" : "Demo reviewer",
    reviewedAt: decision === "PENDING" ? "" : createdAt,
  };
}
if (demo)
  partners.forEach(([partnerName, revenueShareBps, currency, decision], i) => {
    const contractId = crypto.randomUUID();
    const terms = {
      partnerName,
      revenueShareBps,
      currency,
      startDate: year + "-01-01",
      endDate: year + "-12-31",
      paymentFrequency:
        "PAYMENT_FREQUENCY_" + (i % 3 === 1 ? "QUARTERLY" : "MONTHLY"),
    };
    const history: Stored[] = [];
    if (i % 3 === 0)
      history.push(
        record(
          contractId,
          1,
          {
            ...terms,
            revenueShareBps: revenueShareBps - 500,
            endDate: year + "-09-30",
          },
          "APPROVED",
          ago(100 + i),
        ),
      );
    history.push(
      record(contractId, history.length + 1, terms, decision, ago(i)),
    );
    versions.set(contractId, history);
    const retries = i % 5 === 3 ? 1 : 0;
    const prompt = 240 + 31 * i,
      output = 170 + 7 * i;
    logs.push({
      started_at: ago(i),
      model: "Sample extraction",
      outcome: i === 4 ? "NEEDS_REVIEW" : "VALID",
      grpc_code: "OK",
      total_tokens: prompt + output,
      prompt_tokens: prompt,
      candidate_tokens: output,
      thinking_tokens: 0,
      attempt_count: 1 + retries,
      attempts_with_totals: 1,
      retries,
      latency_ms: 10300 + ((i * 3951) % 17700),
      estimated_free_tier_usd: 0,
      estimated_reference_usd: null,
    });
  });
function summary(history: Stored[]): Summary {
  const { terms, key, createdAt, decision } = history[history.length - 1];
  return {
    contract_id: key.contractId,
    version: key.version,
    created_at: createdAt,
    decision,
    partner_name: terms.partnerName,
    revenue_share_bps: terms.revenueShareBps!,
    currency: terms.currency,
    start_date: terms.startDate,
    end_date: terms.endDate,
    payment_frequency: terms.paymentFrequency.replace("PAYMENT_FREQUENCY_", ""),
  };
}
function get(key: Stored["key"]) {
  const history = versions.get(key.contractId);
  const item = history?.[(key.version || history.length) - 1];
  if (!item) throw Error("This sample version is unavailable.");
  return item;
}
export function sampleRequest(
  method: string,
  data: object,
): Workspace | Stored {
  switch (method) {
    case "workspace":
      return {
        storage: true,
        model: null,
        usage: logs,
        contracts: Array.from(versions.values(), summary).sort((a, b) =>
          b.created_at.localeCompare(a.created_at),
        ),
      };
    case "get":
      return get(data as Stored["key"]);
    case "create": {
      const id = crypto.randomUUID();
      const item = record(id, 1, data as Terms, "PENDING", ago(0));
      versions.set(id, [item]);
      return item;
    }
    case "revise": {
      const { base, terms } = data as { base: Stored["key"]; terms: Terms };
      const history = versions.get(base.contractId);
      if (history?.length !== base.version)
        throw Error("Load the latest version before editing.");
      const item = record(
        base.contractId,
        base.version + 1,
        terms,
        "PENDING",
        ago(0),
      );
      history.push(item);
      return item;
    }
    case "review": {
      const { key, decision, reviewer } = data as Stored;
      const item = get(key);
      if (item.decision !== "PENDING")
        throw Error("This version already has a decision.");
      return Object.assign(item, { decision, reviewer, reviewedAt: ago(0) });
    }
    default:
      throw Error("This action is unavailable in the sample workspace.");
  }
}
const evidence = [
  { field: "partner_name", pageNumber: 1, quote: "Partner: Kestrel Media." },
  {
    field: "start_date",
    pageNumber: 1,
    quote: "Starting on 1 January " + year,
  },
  { field: "end_date", pageNumber: 1, quote: "ending on 31 December " + year },
  {
    field: "revenue_share_bps",
    pageNumber: 2,
    quote: "Partner share: 65.25% of eligible revenue.",
  },
  { field: "currency", pageNumber: 2, quote: "All payments are in USD." },
  {
    field: "payment_frequency",
    pageNumber: 2,
    quote: "Statements and payments are due monthly.",
  },
];
export const samplePages: Page[] = [
  {
    pageNumber: 1,
    text:
      "Distribution agreement\n\n" +
      evidence[0].quote +
      "\n" +
      evidence[1].quote +
      " and " +
      evidence[2].quote +
      ".",
  },
  {
    pageNumber: 2,
    text:
      "Commercial terms\n\n" +
      evidence
        .slice(3)
        .map((e) => e.quote)
        .join("\n"),
  },
];
export const sampleDraft: Draft = {
  model: "Sample",
  proposedTerms: {
    partnerName: "Kestrel Media",
    revenueShareBps: 6525,
    currency: "USD",
    startDate: year + "-01-01",
    endDate: year + "-12-31",
    paymentFrequency: "PAYMENT_FREQUENCY_MONTHLY",
  },
  evidence,
  validation: { valid: true, violations: [] },
};
