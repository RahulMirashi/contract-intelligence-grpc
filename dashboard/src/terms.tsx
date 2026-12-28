import { demo, sampleDraft, samplePages } from "./demo";
import { useEffect, useState } from "react";
import {
  ArrowLeft,
  Check,
  Upload,
  ChevronRight,
  Sparkles,
  FileText,
  Pencil,
  Calculator,
} from "lucide-react";
import {
  api,
  type Summary,
  type Workspace,
  type Terms,
  type Stored,
  type Page,
  type Payment,
  type Draft,
  type Validation,
  latestTerms,
  date,
  title,
} from "./api";
const blank: Terms = {
  partnerName: "",
  currency: "",
  startDate: "",
  endDate: "",
  paymentFrequency: "PAYMENT_FREQUENCY_UNSPECIFIED",
};
function Fields({ terms, set }: { terms: Terms; set: (v: Terms) => void }) {
  const [share, setShare] = useState(
    terms.revenueShareBps == null ? "" : String(terms.revenueShareBps / 100),
  );
  function change(k: keyof Terms, v: string | number | undefined) {
    set({ ...terms, [k]: v });
  }
  return (
    <div className="fields">
      <label className="wide">
        Partner name
        <input
          required
          value={terms.partnerName}
          onChange={(e) => change("partnerName", e.target.value)}
        />
      </label>
      <label>
        Revenue share (%)
        <input
          type="number"
          required
          min="0"
          max="100"
          step="0.01"
          value={share}
          onChange={(e) => {
            setShare(e.target.value);
            change(
              "revenueShareBps",
              e.target.value === ""
                ? undefined
                : Math.round(e.target.valueAsNumber * 100),
            );
          }}
        />
      </label>
      <label>
        Currency
        <input
          placeholder="USD"
          required
          maxLength={3}
          value={terms.currency}
          onChange={(e) => change("currency", e.target.value.toUpperCase())}
        />
      </label>
      <label>
        Start date
        <input
          type="date"
          required
          value={terms.startDate}
          onChange={(e) => change("startDate", e.target.value)}
        />
      </label>
      <label>
        End date
        <input
          type="date"
          required
          value={terms.endDate}
          onChange={(e) => change("endDate", e.target.value)}
        />
      </label>
      <label className="wide">
        Payment frequency
        <select
          value={terms.paymentFrequency}
          onChange={(e) => change("paymentFrequency", e.target.value)}
        >
          <option value="PAYMENT_FREQUENCY_UNSPECIFIED">
            Select frequency
          </option>
          <option value="PAYMENT_FREQUENCY_MONTHLY">Monthly</option>
          <option value="PAYMENT_FREQUENCY_QUARTERLY">Quarterly</option>
        </select>
      </label>
    </div>
  );
}
function useTask() {
  const [error, setError] = useState(""),
    [busy, setBusy] = useState(false);
  async function run(action: () => Promise<void>) {
    setError("");
    setBusy(true);
    try {
      await action();
    } catch (e) {
      setError(e instanceof Error ? e.message : "Request failed");
    } finally {
      setBusy(false);
    }
  }
  return { busy, run, message: error && <p role="alert">{error}</p> };
}
function SourcePages({ pages, draft }: { pages: Page[]; draft?: Draft }) {
  const [selected, select] = useState<Draft["evidence"][number]>();
  function reveal(entry: Draft["evidence"][number]) {
    select(entry);
    const target = document.getElementById(
      "source-" + entry.pageNumber,
    ) as HTMLDetailsElement | null;
    if (target) {
      target.open = true;
      requestAnimationFrame(() =>
        (target.querySelector("mark") ?? target).scrollIntoView({
          block: "center",
        }),
      );
    }
  }
  return (
    <>
      <div className="pages">
        {pages.map((p) => {
          const quote =
            selected?.pageNumber === p.pageNumber ? selected.quote : "";
          const index = quote ? p.text.indexOf(quote) : -1;
          return (
            <details
              key={p.pageNumber}
              id={"source-" + p.pageNumber}
              open={p.pageNumber === 1}
            >
              <summary>Page {p.pageNumber}</summary>
              <pre>
                {index < 0 ? (
                  p.text || "Blank page"
                ) : (
                  <>
                    {p.text.slice(0, index)}
                    <mark>{quote}</mark>
                    {p.text.slice(index + quote.length)}
                  </>
                )}
              </pre>
            </details>
          );
        })}
      </div>
      {draft && (
        <>
          <h3>Original evidence</h3>
          <p>Select a quote to highlight it on the source page.</p>
          {draft.evidence.map((e) => (
            <blockquote key={e.field}>
              <button
                type="button"
                className="citation"
                aria-pressed={selected === e}
                onClick={() => reveal(e)}
              >
                <b>
                  {e.field === "revenue_share_bps"
                    ? "Revenue share"
                    : title(e.field)}{" "}
                  &middot; p. {e.pageNumber}
                </b>
                <span>{e.quote}</span>
              </button>
            </blockquote>
          ))}
          {!draft.validation.valid && (
            <p className="notice">
              Check missing or invalid values before saving.{" "}
              {draft.validation.violations.map((v) => v.message).join(" ")}
            </p>
          )}
        </>
      )}
    </>
  );
}
export function Editor({
  loadSample,
  ws,
  base,
  done,
  refresh,
}: {
  loadSample: boolean;
  ws: Workspace;
  base?: Summary;
  done: (id: string) => void;
  refresh: () => Promise<void>;
}) {
  const [initial] = useState(base ? latestTerms(base) : blank);
  const [terms, set] = useState(
    loadSample ? sampleDraft.proposedTerms : initial,
  );
  const [file, setFile] = useState<File>(),
    [pages, show] = useState<Page[]>(loadSample ? samplePages : []),
    [draft, setDraft] = useState<Draft | undefined>(
      loadSample ? sampleDraft : undefined,
    ),
    [revision, bump] = useState(0);
  const { run, busy, message } = useTask();
  function preview(pdf: File) {
    void run(async () => {
      if (
        draft &&
        !confirm(
          "Changing the PDF clears the extracted fields and your edits. Continue?",
        )
      )
        return;
      if (pdf.size > 8 * 1024 * 1024) throw Error("Choose a PDF up to 8 MB.");
      const doc = await api<{ pages: Page[] }>("ingest", pdf);
      if (draft) {
        set(base ? latestTerms(base) : blank);
        bump((n) => n + 1);
        setDraft(undefined);
      }
      setFile(pdf);
      show(doc.pages);
    });
  }
  function extract() {
    if (
      !file ||
      !confirm(
        "Send all page text to Gemini and replace the current form with the extracted draft?",
      )
    )
      return;
    void run(async () => {
      try {
        const result = await api<Draft>("extract", file);
        setDraft(result);
        set(result.proposedTerms);
        bump((n) => n + 1);
      } finally {
        await refresh();
      }
    });
  }
  function submit() {
    void run(async () => {
      const check = await api<Validation>("validate", terms);
      if (!check.valid)
        throw Error(check.violations.map((v) => v.message).join(" "));
      const saved = base
        ? await api<Stored>("revise", {
            base: { contractId: base.contract_id, version: base.version },
            terms,
          })
        : await api<Stored>("create", terms);
      done(saved.key.contractId);
    });
  }
  return (
    <>
      {message}
      <fieldset
        disabled={busy}
        data-draft-active={
          terms !== initial || file || busy ? "true" : undefined
        }
        className="split"
      >
        <section className="card box">
          <h2>
            <FileText />
            Source document
          </h2>
          {demo ? (
            <>
              <p>
                Inspect a pre-filled example from a fictional agreement. No
                document is uploaded and no AI request is sent.
              </p>
              {!draft && (
                <button
                  type="button"
                  onClick={() => {
                    if (
                      terms !== initial &&
                      !confirm("Replace your edits with the sample?")
                    )
                      return;
                    show(samplePages);
                    setDraft(sampleDraft);
                    set(sampleDraft.proposedTerms);
                    bump((n) => n + 1);
                  }}
                >
                  <Sparkles />
                  Load sample draft
                </button>
              )}
            </>
          ) : (
            <>
              <p>Preview a synthetic PDF locally. Up to 8 MB and 100 pages.</p>
              <label className="upload">
                <Upload />
                {file?.name ?? "Choose a PDF"}
                <input
                  type="file"
                  accept=".pdf,application/pdf"
                  onChange={(e) => {
                    const f = e.target.files?.[0];
                    if (f) preview(f);
                    e.target.value = "";
                  }}
                />
              </label>
              {file && (
                <>
                  <p>
                    {pages.length} pages ·{" "}
                    {ws.model
                      ? "Extraction sends all page text to " + ws.model + "."
                      : "Gemini is disabled. Start the server with GEMINI_API_KEY to enable it."}
                  </p>
                  <button disabled={!ws.model} onClick={extract}>
                    <Sparkles />
                    Extract with Gemini
                  </button>
                </>
              )}
            </>
          )}
          {pages.length > 0 && (
            <SourcePages key={revision} pages={pages} draft={draft} />
          )}
        </section>
        <form
          className="card box"
          onSubmit={(e) => {
            e.preventDefault();
            submit();
          }}
        >
          <h2>Contract terms</h2>
          <p>
            {demo
              ? "Changes last until you reload this page."
              : "Only these terms will be saved. Check them against the original before review."}
          </p>
          <Fields terms={terms} key={revision} set={set} />
          <button className="primary" disabled={!ws.storage}>
            {base ? "Save new version" : "Save contract"}
            <ChevronRight />
          </button>
        </form>
      </fieldset>
      {busy && <p role="status">Processing request…</p>}
    </>
  );
}
function termRows(t: Terms): Record<string, string> {
  return {
    Partner: t.partnerName,
    "Revenue share": (t.revenueShareBps ?? 0) / 100 + "%",
    Currency: t.currency,
    "Payment frequency": title(
      t.paymentFrequency.replace("PAYMENT_FREQUENCY_", ""),
    ),
    "Start date": date(t.startDate),
    "End date": date(t.endDate),
  };
}
export function Detail({
  pay,
  rows,
  id,
  back,
  refresh,
  revise,
}: {
  rows: Summary[];
  pay: () => void;
  id: string;
  back: () => void;
  refresh: () => Promise<void>;
  revise: (s: Summary) => void;
}) {
  const latest = rows.find((r) => r.contract_id === id);
  const [previous, setPrevious] = useState<Stored>();
  const [version, choose] = useState(0),
    [item, set] = useState<Stored>(),
    [reviewer, name] = useState(""),
    [problem, fail] = useState("");
  const { busy, run, message } = useTask();
  useEffect(() => {
    let active = true;
    setPrevious(undefined);
    set(undefined);
    fail("");
    api<Stored>("get", { contractId: id, version })
      .then(async (s) => {
        if (!active) return;
        set(s);
        if (s.key.version > 1) {
          const before = await api<Stored>("get", {
            contractId: id,
            version: s.key.version - 1,
          });
          if (active) setPrevious(before);
        }
      })
      .catch((e) => {
        if (active) fail(e.message);
      });
    return () => {
      active = false;
    };
  }, [id, version, latest]);
  function review(decision: string) {
    if (
      !item ||
      !confirm(
        title(decision === "APPROVED" ? "APPROVE" : "REJECT") +
          " version " +
          item.key.version +
          "? This decision is final.",
      )
    )
      return;
    void run(async () => {
      set(
        await api<Stored>("review", {
          key: item.key,
          decision,
          reviewer: reviewer.trim(),
        }),
      );
      await refresh();
    });
  }
  return (
    <>
      <button className="link back" onClick={back}>
        <ArrowLeft />
        All contracts
      </button>
      {problem && <p role="alert">{problem}</p>}
      {message}
      {item && (
        <div className="split">
          <section className="card box">
            <div className="row">
              <h2>{item.terms.partnerName}</h2>
              {latest && latest.version === item.key.version && (
                <button disabled={busy} onClick={() => revise(latest)}>
                  <Pencil />
                  Revise
                </button>
              )}
            </div>
            <p className="id">{id}</p>
            {previous && (
              <p className="comparison">
                Compared with version {previous.key.version} ·{" "}
                {
                  Object.keys(termRows(item.terms)).filter(
                    (k) =>
                      termRows(previous.terms)[k] !== termRows(item.terms)[k],
                  ).length
                }{" "}
                fields changed
              </p>
            )}
            <dl>
              {Object.entries(termRows(item.terms)).map(([k, v]) => (
                <div key={k}>
                  <dt>{k}</dt>
                  <dd>
                    {previous && termRows(previous.terms)[k] !== v && (
                      <del>{termRows(previous.terms)[k]}</del>
                    )}
                    {v}
                  </dd>
                </div>
              ))}
            </dl>
            {latest?.version === item.key.version && (
              <button onClick={pay}>
                <Calculator />
                Estimate payment
              </button>
            )}
          </section>
          <section className="card box">
            <h2>Version history</h2>
            <label>
              Choose a version
              <select
                disabled={busy}
                value={item.key.version}
                onChange={(e) => choose(Number(e.target.value))}
              >
                {Array.from(
                  { length: Math.max(latest?.version ?? 0, item.key.version) },
                  (_, i) =>
                    Math.max(latest?.version ?? 0, item.key.version) - i,
                ).map((n) => (
                  <option key={n} value={n}>
                    Version {n}
                    {n === latest?.version ? " (latest)" : ""}
                  </option>
                ))}
              </select>
            </label>
            <p>Created {date(item.createdAt)}</p>
            <h3>{title(item.decision)}</h3>
            {item.decision !== "PENDING" ? (
              <p>
                Reviewed by {item.reviewer} on {date(item.reviewedAt)}
              </p>
            ) : (
              <>
                <label>
                  Reviewer name
                  <input
                    value={reviewer}
                    disabled={busy}
                    onChange={(e) => name(e.target.value)}
                  />
                </label>
                <p>Each version allows one final decision.</p>
                <div className="actions">
                  <button
                    disabled={busy || !reviewer.trim()}
                    onClick={() => review("REJECTED")}
                  >
                    Reject
                  </button>
                  <button
                    className="primary"
                    disabled={busy || !reviewer.trim()}
                    onClick={() => review("APPROVED")}
                  >
                    <Check />
                    Approve
                  </button>
                </div>
              </>
            )}
          </section>
        </div>
      )}
    </>
  );
}
export function Payments({
  rows,
  initialId,
}: {
  rows: Summary[];
  initialId: string;
}) {
  const [id, select] = useState(initialId),
    [manual, set] = useState(blank),
    [amount, enter] = useState(""),
    [result, save] = useState<Payment>();
  const { run, busy, message } = useTask();
  const row = rows.find((r) => r.contract_id === id);
  const terms = row ? latestTerms(row) : manual;
  return (
    <form
      className="split"
      onChange={() => save(undefined)}
      onSubmit={(e) => {
        e.preventDefault();
        void run(async () =>
          save(
            await api<Payment>("payment", { terms, eligibleRevenue: amount }),
          ),
        );
      }}
    >
      <fieldset disabled={busy} className="card box">
        <h2>Payment terms</h2>
        <label>
          Contract
          <select value={id} onChange={(e) => select(e.target.value)}>
            <option value="">Enter manually</option>
            {rows.map((r) => (
              <option key={r.contract_id} value={r.contract_id}>
                {r.partner_name} · v{r.version} · {r.contract_id.slice(0, 8)}
              </option>
            ))}
          </select>
        </label>
        {row ? (
          <p>
            {row.revenue_share_bps / 100}% partner share ·{" "}
            {title(row.payment_frequency)} · {row.currency}
          </p>
        ) : (
          <Fields terms={terms} set={set} />
        )}
        <label>
          Eligible revenue {terms.currency}
          <input
            required
            inputMode="decimal"
            placeholder="10000.00"
            value={amount}
            onChange={(e) => enter(e.target.value)}
          />
        </label>
        <button className="primary">
          <Calculator />
          Calculate split
        </button>
        {message}
      </fieldset>
      <section className="card box">
        <h2>Payment estimate</h2>
        <p>
          One period of eligible revenue. Estimates are independent of approval
          status and never transfer funds.
        </p>
        {result && (
          <dl aria-live="polite">
            <div>
              <dt>Partner</dt>
              <dd>
                {result.currency} {result.partnerAmount}
              </dd>
            </div>
            <div>
              <dt>Platform</dt>
              <dd>
                {result.currency} {result.platformAmount}
              </dd>
            </div>
          </dl>
        )}
      </section>
    </form>
  );
}
