import { demo, publicDemo } from "./demo";
import { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  LayoutDashboard,
  Files,
  Calculator,
  Activity,
  RefreshCw,
  Plus,
  ChevronRight,
  ArrowUpRight,
  Search,
  Sparkles,
  ArrowRight,
  FileText,
  Database,
  CircleAlert,
} from "lucide-react";
import {
  api,
  type Summary,
  type Workspace,
  type Usage,
  date,
  num,
  seconds,
  title,
  isTest,
} from "./api";
import { Editor, Detail, Payments } from "./terms";
import "./style.css";

const tabs = {
  Overview: LayoutDashboard,
  Contracts: Files,
  Payments: Calculator,
  "AI usage": Activity,
};
type Tab = keyof typeof tabs;
type Screen = Tab | "New contract" | "Review contract";
const statuses = ["PENDING", "APPROVED", "REJECTED"];
export function Badge({ value }: { value: string }) {
  return (
    <span className={"badge " + value}>
      <i />
      {title(value)}
    </span>
  );
}
function Status({
  rows,
  filter,
}: {
  rows: Summary[];
  filter: (s: string) => void;
}) {
  let start = 0;
  const grouped = statuses.map((s) => {
    const count = rows.filter((r) => r.decision === s).length;
    const size = (100 * count) / (rows.length || 1);
    const offset = start;
    start += size;
    return { s, count, size, offset };
  });
  return (
    <section className="card status">
      <div className="row">
        <h2>Contract status</h2>
        <button className="link" onClick={() => filter("")}>
          View all <ArrowUpRight />
        </button>
      </div>
      <div className="breakdown">
        <div className="ring">
          <svg viewBox="0 0 120 120" aria-hidden="true">
            <circle cx="60" cy="60" r="52" stroke="var(--line)" />
            {grouped.map(
              ({ s, size, offset }) =>
                size > 0 && (
                  <circle
                    key={s}
                    cx="60"
                    cy="60"
                    r="52"
                    className={s}
                    pathLength="100"
                    stroke="currentColor"
                    strokeDasharray={
                      Math.max(
                        size - (size === 100 ? 0 : Math.min(size / 3, 0.7)),
                        0.01,
                      ) + " 100"
                    }
                    strokeDashoffset={-offset}
                  />
                ),
            )}
          </svg>
          <div>
            <strong>{num(rows.length)}</strong>
            <small>Contracts</small>
          </div>
        </div>
        <div className="legend">
          {grouped.map(({ s, count, size }) => (
            <button key={s} onClick={() => filter(s)}>
              <i className={s} />
              {title(s)}
              <b>{count}</b>
              <small>{Math.round(size)}%</small>
            </button>
          ))}
        </div>
      </div>
    </section>
  );
}
function UsageCard({ logs, open }: { logs: Usage[]; open: () => void }) {
  const tokens = logs.reduce((n, x) => n + (x.total_tokens ?? 0), 0);
  const avg = logs.reduce((n, x) => n + x.latency_ms, 0) / logs.length;
  return (
    <section className="card usage">
      <svg
        className="wave"
        viewBox="0 0 510 220"
        preserveAspectRatio="none"
        aria-hidden="true"
      >
        {Array.from({ length: 38 }, (_, i) => (
          <path
            key={i}
            d={`M-20 ${70 + i * 2} C 115 ${225 - i * 3}, 210 ${-60 + i * 6}, 319 ${76 + i * 1.4} S 461 ${201 - i * 6}, 550 ${-32 + i * 4}`}
          />
        ))}
      </svg>
      <div className="row">
        <h2>
          <Sparkles />
          AI usage
        </h2>
        <button className="link" onClick={open}>
          View details <ArrowUpRight />
        </button>
      </div>
      <div className="volume">
        <strong>{num(logs.length)}</strong>{" "}
        <span>
          {demo ? "Sample" : "Live"} extraction{logs.length === 1 ? "" : "s"}
        </span>
      </div>
      <div className="metrics">
        <div>
          <small>Reported tokens</small>
          <b>
            {num(logs.some((l) => l.total_tokens !== null) ? tokens : null)}
          </b>
        </div>
        <div>
          <small>Avg. latency</small>
          <b>{logs.length ? seconds(avg) : "—"}</b>
        </div>
        <div>
          <small>Free-tier estimate</small>
          <b>
            $
            {logs
              .reduce((sum, log) => sum + log.estimated_free_tier_usd, 0)
              .toFixed(2)}
          </b>
        </div>
      </div>
    </section>
  );
}
function Library({
  rows,
  recent,
  open,
  filter,
  all,
}: {
  rows: Summary[];
  recent: boolean;
  open: (r: Summary) => void;
  filter: string;
  all: () => void;
}) {
  const [query, search] = useState(""),
    [status, setStatus] = useState(filter),
    [page, setPage] = useState(0);
  const results = recent
    ? rows
    : rows.filter(
        (r) =>
          (!status || status === r.decision) &&
          (r.partner_name + " " + r.contract_id)
            .toLowerCase()
            .includes(query.trim().toLowerCase()),
      );
  const per = recent ? 5 : 10;
  const offset = Math.min(
    page * per,
    Math.max(0, Math.ceil(results.length / per) - 1) * per,
  );
  return (
    <section className="card library">
      <div className="row tools">
        <h2>
          {recent ? "Recent contracts" : "All contracts"}
          {!recent && <small> ({results.length})</small>}
        </h2>
        {recent ? (
          <button className="link" onClick={all}>
            View all contracts <ArrowRight />
          </button>
        ) : (
          <div className="filters">
            <label className="search">
              <Search />
              <input
                placeholder="Search partner or ID"
                aria-label="Search contracts"
                value={query}
                onChange={(e) => {
                  search(e.target.value);
                  setPage(0);
                }}
              />
            </label>
            <select
              aria-label="Filter by status"
              value={status}
              onChange={(e) => {
                setStatus(e.target.value);
                setPage(0);
              }}
            >
              <option value="">All statuses</option>
              {statuses.map((s) => (
                <option key={s} value={s}>
                  {title(s)}
                </option>
              ))}
            </select>
          </div>
        )}
      </div>
      <div className="scroll">
        <table>
          <thead>
            <tr>
              {[
                "Partner",
                "Status",
                "Revenue share",
                "Frequency",
                "Last revised",
                "",
              ].map((h) => (
                <th key={h}>{h}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {results.slice(offset, offset + per).map((r) => (
              <tr key={r.contract_id} className="click" onClick={() => open(r)}>
                <td>
                  <button className="partner" title={r.contract_id}>
                    {demo ? (
                      <span
                        className={
                          "file monogram tone" +
                          (r.partner_name.charCodeAt(0) % 5)
                        }
                      >
                        {r.partner_name
                          .split(/\s+/)
                          .slice(0, 2)
                          .map((w) => w[0])
                          .join("")
                          .toUpperCase()}
                      </span>
                    ) : (
                      <span className="file">
                        <FileText />
                      </span>
                    )}
                    <span>
                      {r.partner_name}
                      <small>
                        {r.contract_id.slice(0, 8)} · v{r.version}
                      </small>
                    </span>
                  </button>
                </td>
                <td>
                  <Badge value={r.decision} />
                </td>
                <td>
                  {r.revenue_share_bps / 100}% <small>{r.currency}</small>
                </td>
                <td>{title(r.payment_frequency)}</td>
                <td>{date(r.created_at)}</td>
                <td>
                  <ChevronRight />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {!results.length && (
        <p className="empty">
          {rows.length
            ? "No contracts match these filters."
            : "No contracts yet. Create a contract to begin."}
        </p>
      )}
      {!recent && results.length > per && (
        <div className="row pager">
          <button disabled={!offset} onClick={() => setPage(offset / per - 1)}>
            Previous
          </button>
          {offset + 1}–{Math.min(results.length, offset + per)} of{" "}
          {results.length}
          <button
            disabled={offset + per >= results.length}
            onClick={() => setPage(offset / per + 1)}
          >
            Next
          </button>
        </div>
      )}
    </section>
  );
}
function ActivityLog({ rows }: { rows: Usage[] }) {
  const [test, set] = useState(false);
  const logs = rows.filter((r) => isTest(r) === test);
  return (
    <section className="card library">
      <div className="row tools">
        <h2>Extraction history</h2>
        {demo ? (
          <small>Illustrative data</small>
        ) : (
          <select
            aria-label="Usage source"
            value={test ? "test" : "live"}
            onChange={(e) => set(e.target.value === "test")}
          >
            <option value="live">Live service</option>
            <option value="test">Simulated tests</option>
          </select>
        )}
      </div>
      <div className="scroll">
        <table>
          <thead>
            <tr>
              {[
                "Time (UTC)",
                "Model",
                "Outcome",
                "Tokens",
                "Latency",
                "Retries",
                "Est. USD",
              ].map((h) => (
                <th key={h}>{h}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {logs.map((l, i) => (
              <tr key={i}>
                <td>
                  {date(l.started_at)}
                  <small className="sub">
                    {new Date(l.started_at).toISOString().slice(11, 19)}
                  </small>
                </td>
                <td>{isTest(l) ? "Test provider" : (l.model ?? "Disabled")}</td>
                <td>
                  <Badge value={l.outcome} />
                  {l.grpc_code !== "OK" && (
                    <small className="sub">{l.grpc_code}</small>
                  )}
                </td>
                <td>
                  {num(l.total_tokens)}
                  {l.attempts_with_totals < l.attempt_count ? " *" : ""}
                  <small className="sub">
                    In {num(l.prompt_tokens)} · Out {num(l.candidate_tokens)} ·
                    Thinking {num(l.thinking_tokens)}
                  </small>
                </td>
                <td>{seconds(l.latency_ms)}</td>
                <td>{l.retries}</td>
                <td>
                  ${l.estimated_free_tier_usd.toFixed(2)}
                  {l.estimated_reference_usd != null && (
                    <small className="sub">
                      Ref. ${l.estimated_reference_usd}
                    </small>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {!logs.length && <p className="empty">No extractions in this view.</p>}
      <p className="note">
        * Some attempts lack usage data. Estimates assume free-tier access.
        Reference values use configured comparison rates.
      </p>
    </section>
  );
}

function App() {
  const [ws, update] = useState<Workspace>(),
    [error, fail] = useState(""),
    [loading, setLoading] = useState(false);
  const [loadSample, setLoadSample] = useState(false);
  const [paymentId, setPaymentId] = useState("");
  const [screen, setScreen] = useState<Screen>("Overview"),
    [filter, setFilter] = useState(""),
    [id, select] = useState(""),
    [edit, setEdit] = useState<Summary>();
  async function refresh() {
    setLoading(true);
    try {
      update(await api<Workspace>("workspace"));
      fail("");
    } catch (e) {
      fail(String(e));
    } finally {
      setLoading(false);
    }
  }
  useEffect(() => {
    void refresh();
  }, []);
  function go(next: Screen, status = "") {
    if (
      screen === "New contract" &&
      next !== "Review contract" &&
      document.querySelector("[data-draft-active]") &&
      !confirm("Leave the editor and discard this unsaved draft?")
    )
      return;
    setLoadSample(false);
    setPaymentId("");
    setFilter(status);
    setScreen(next);
    setEdit(undefined);
    select("");
    window.scrollTo(0, 0);
  }
  function view(key: string) {
    go("Review contract");
    select(key);
  }
  const contracts = ws?.contracts ?? [],
    logs = ws?.usage ?? [];
  const current =
    screen === "Review contract" || screen === "New contract"
      ? "Contracts"
      : screen;
  const subtitle = {
    Overview: "Monitor contract reviews and extraction activity.",
    Contracts: "Search the latest versions and review partner terms.",
    Payments: "Estimate a revenue split for one payment period.",
    "AI usage": "Usage and outcomes across the latest 500 extraction requests.",
    "New contract": "Enter terms manually or start with a synthetic PDF.",
    "Review contract": "Inspect terms, review a version or prepare a revision.",
  };
  return (
    <>
      <header>
        <div className="bar">
          <button className="brand" onClick={() => go("Overview")}>
            <svg width="35" height="35" viewBox="0 0 36 36" aria-hidden="true">
              <rect width="36" height="36" rx="10" fill="#103f3b" />
              <path d="M8 11 19 5l10 5-11 6z" fill="#8df3cf" />
              <path d="M8 15 18 20l11-6v5l-11 6-10-5z" fill="#fff" />
              <path d="M8 23 18 28l11-6v4l-11 6-10-5z" fill="#5ed5ae" />
            </svg>
            Contract<span>IQ</span>
          </button>
          <nav>
            {(Object.keys(tabs) as Tab[]).map((t) => {
              const Icon = tabs[t];
              return (
                <button
                  key={t}
                  aria-current={current === t ? "page" : undefined}
                  onClick={() => go(t)}
                >
                  <Icon />
                  {t}
                </button>
              );
            })}
          </nav>
          {demo ? (
            !publicDemo && (
              <a className="switch" href="/">
                Exit demo <ArrowUpRight />
              </a>
            )
          ) : (
            <div className="connection">
              <Database />
              {error
                ? "Offline"
                : ws?.storage
                  ? "PostgreSQL"
                  : ws
                    ? "Local only"
                    : "Connecting"}
              <i className={ws?.storage && !error ? "APPROVED" : "PENDING"} />
            </div>
          )}
        </div>
      </header>
      <main>
        {demo && (
          <div className="demoBar">
            <span>
              <Sparkles />
              Demo workspace
            </span>{" "}
            {publicDemo ? "Use fictional terms only" : "Fictional data"} · Reload
            to reset changes.
          </div>
        )}
        <div className="row heading">
          <div>
            <h1>{edit ? "Revise contract" : screen}</h1>
            <p>
              {demo && screen === "New contract"
                ? "Use the sample to inspect evidence or enter your own fictional terms."
                : edit
                  ? "Save your changes as a new pending version."
                  : subtitle[screen]}
            </p>
          </div>
          <div className="actions">
            {screen === "Overview" &&
              (demo ? (
                <button
                  className="sampleBtn"
                  onClick={() => {
                    go("New contract");
                    setLoadSample(true);
                  }}
                >
                  <Sparkles />
                  Sample draft
                </button>
              ) : (
                <a className="switch" href="/?demo">
                  Try demo <ArrowUpRight />
                </a>
              ))}
            {!demo && (
              <button
                aria-label="Refresh workspace"
                title="Refresh workspace"
                className="icon"
                disabled={loading}
                onClick={refresh}
              >
                <RefreshCw className={loading ? "spin" : ""} />
              </button>
            )}
            {screen !== "New contract" && (
              <button className="primary" onClick={() => go("New contract")}>
                <Plus />
                New contract
              </button>
            )}
          </div>
        </div>
        {error && <p role="alert">{error}</p>}
        {ws && !ws.storage && (
          <p className="notice">
            <CircleAlert />
            Storage is off. Start the server with PostgreSQL to save contracts
            and track usage.
          </p>
        )}
        {ws && (
          <>
            {screen === "Overview" && (
              <div className="panels">
                <Status rows={contracts} filter={(s) => go("Contracts", s)} />
                <UsageCard
                  logs={logs.filter((l) => !isTest(l))}
                  open={() => go("AI usage")}
                />
              </div>
            )}
            {(screen === "Contracts" || screen === "Overview") && (
              <Library
                key={screen + filter}
                rows={contracts}
                recent={screen === "Overview"}
                open={(r) => view(r.contract_id)}
                filter={filter}
                all={() => go("Contracts")}
              />
            )}
            {screen === "AI usage" && <ActivityLog rows={logs} />}
            {screen === "New contract" && (
              <Editor
                loadSample={loadSample}
                ws={ws}
                base={edit}
                refresh={refresh}
                done={(key) => {
                  void refresh();
                  view(key);
                }}
              />
            )}
            {screen === "Review contract" && (
              <Detail
                pay={() => {
                  go("Payments");
                  setPaymentId(id);
                }}
                id={id}
                rows={contracts}
                refresh={refresh}
                revise={(row) => {
                  go("New contract");
                  setEdit(row);
                }}
                back={() => go("Contracts")}
              />
            )}
            {screen === "Payments" && (
              <Payments rows={contracts} initialId={paymentId} />
            )}
          </>
        )}
      </main>
    </>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
