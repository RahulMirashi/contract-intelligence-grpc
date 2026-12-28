import { demo, sampleRequest } from "./demo";
export type Decision = "APPROVED" | "PENDING" | "REJECTED";
export type Summary = {
  contract_id: string;
  version: number;
  partner_name: string;
  revenue_share_bps: number;
  currency: string;
  payment_frequency: string;
  start_date: string;
  end_date: string;
  created_at: string;
  decision: Decision;
};
export type Usage = {
  started_at: string;
  model: string | null;
  outcome: string;
  grpc_code: string;
  total_tokens: number | null;
  prompt_tokens: number | null;
  candidate_tokens: number | null;
  thinking_tokens: number | null;
  attempts_with_totals: number;
  attempt_count: number;
  retries: number;
  latency_ms: number;
  estimated_free_tier_usd: number;
  estimated_reference_usd: number | null;
};
export type Workspace = {
  contracts?: Summary[];
  usage?: Usage[];
  storage: boolean;
  model: string | null;
};
export type Terms = {
  partnerName: string;
  revenueShareBps?: number;
  currency: string;
  startDate: string;
  endDate: string;
  paymentFrequency: string;
};
export type Stored = {
  key: { contractId: string; version: number };
  terms: Terms;
  decision: Decision;
  reviewer: string;
  reviewedAt: string;
  createdAt: string;
};
export type Draft = {
  proposedTerms: Terms;
  evidence: { field: string; pageNumber: number; quote: string }[];
  model: string;
  validation: Validation;
};
export type Validation = {
  valid: boolean;
  violations: { field: string; message: string }[];
};
export type Page = { pageNumber: number; text: string };
export type Payment = {
  currency: string;
  partnerAmount: string;
  platformAmount: string;
};

export async function api<T>(method: string, data: object = {}): Promise<T> {
  if (demo && method !== "payment" && method !== "validate")
    return sampleRequest(method, data) as T;
  const headers: Record<string, string> = { "X-Dashboard": "1" };
  if (!(data instanceof File)) headers["Content-Type"] = "application/json";
  const res = await fetch("/api/" + method, {
    method: "POST",
    headers,
    body: data instanceof File ? data : JSON.stringify(data),
  });
  if (!res.ok)
    throw new Error((await res.text()) || "Request failed. Try again shortly.");
  return res.json();
}
export const date = (v: string) =>
  new Date(v).toLocaleDateString("en-GB", {
    day: "numeric",
    month: "short",
    year: "numeric",
    timeZone: "UTC",
  });
export const title = (v: string) =>
  v.charAt(0).toUpperCase() + v.slice(1).toLowerCase().replaceAll("_", " ");
export const num = (v: number | null) =>
  v == null ? "—" : v.toLocaleString("en-GB");
export const seconds = (n: number) => (n / 1000).toFixed(2) + " s";
export const isTest = (u: Usage) => !!u.model?.startsWith("gemini-test-");
export const latestTerms = (r: Summary): Terms => ({
  partnerName: r.partner_name,
  revenueShareBps: r.revenue_share_bps,
  currency: r.currency,
  startDate: r.start_date,
  endDate: r.end_date,
  paymentFrequency: "PAYMENT_FREQUENCY_" + r.payment_frequency,
});
