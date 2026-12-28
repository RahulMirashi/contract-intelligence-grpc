# Contract Intelligence gRPC

A Java service that checks proposed commercial terms before a person reviews them.
It validates structured inputs and estimates the partner and platform shares of revenue.
It can extract draft terms from synthetic PDFs with Gemini and cite their source pages.
With PostgreSQL enabled, it records contract history and [audits each extraction](#ai-usage-and-extraction-audit).

![ContractIQ dashboard showing twelve fictional contracts and illustrative AI usage](docs/dashboard.png)

## Run locally with Docker Compose

With Docker Desktop running Linux containers and PowerShell 7, run these
commands from the project root. The first build downloads the Java, Node.js
and PostgreSQL images and runs the Java tests that require no credentials.

```powershell
./scripts/compose.ps1
./scripts/compose.ps1 status
```

Open [the Docker demo](http://127.0.0.1:5180/?demo) to explore the fictional
contracts or [the Docker workspace](http://127.0.0.1:5180/) to save synthetic
contracts in the containerised database. The native dashboard uses port 5173.
Compose publishes only port 5180 on the host loopback interface. PostgreSQL
and gRPC have no published ports. The containers receive no Gemini key.

The helper generates a password in the ignored `private/compose.password` file.
Keep this file with the local database volume. Stop the containers with
`./scripts/compose.ps1 stop`. The named volume retains your saved contracts.
The container database is independent of the native PostgreSQL cluster.

For other shells, set `CONTRACTIQ_DB_PASSWORD` to a persistent local secret
and run `docker compose up --build -d`. Use the same variable for subsequent
Compose commands. Do not expose this unauthenticated workspace publicly.

## React and TypeScript dashboard

The [dashboard](dashboard/src/main.tsx) runs locally on a trusted workstation
with synthetic data. Use PowerShell 7, Node.js 24 with npm, JDK 17+ and Maven
3.9+. Stop any standalone ContractServer first. Run from the repository root.

```powershell
npm.cmd --prefix dashboard ci
npm.cmd --prefix dashboard run build
./scripts/database.ps1
mvn compile exec:java "-Dexec.mainClass=io.github.rahulmirashi.contracts.DashboardServer"
```

For subsequent starts, run `./scripts/dashboard.ps1` from PowerShell 7 in the
repository root. It reuses the built UI, starts the local database and runs Java
in the foreground. Keep that terminal open while using the dashboard.

Open [the dashboard](http://127.0.0.1:5173) using that exact address. Ctrl+C
stops both Java listeners. Stop PostgreSQL separately with
`./scripts/database.ps1 stop` when you finish. For frontend development run
`npm.cmd --prefix dashboard run watch` in another terminal and refresh the browser
after rebuilding.

### Try the local demo

With the server running, open [the demo workspace](http://127.0.0.1:5173/?demo)
or select **Try demo** on the overview. No Gemini key or PostgreSQL setup is
needed for the demo. The Java service must be running for validation and payments.

1. Open **Aurora Music** to compare the share and end date against version 1.
   Select **Estimate payment** and enter 100000 to see the USD 65,250.00 partner share.
2. On **Overview**, select **Sample draft**. Select a quotation under **Original
   evidence** to highlight the matching passage in the two-page sample text.
3. Edit the terms, save a pending contract and review the decision history.
   Reload the page to restore all twelve fictional partners.

The demo uses illustrative extraction results and usage figures. Edits live only
in this tab's memory. The browser sends the terms to the local Java validator
and payment calculator. For an external audience, use the separate public demo
mode below to restrict the server as well as the UI.

## Public recruiter sandbox

Step 8.3 adds a separate startup mode for the public demo. Preview the same mode
locally at [127.0.0.1:5181](http://127.0.0.1:5181/) with Docker Compose.

```powershell
docker compose -f compose.demo.yaml up --build --detach --wait
```

The home page opens the fictional workspace directly. Recruiters can inspect
version history, highlight evidence in a sample draft, save and review changes in
their tab, and compute a payment split. The extraction result and usage figures are
illustrative. Reloading resets the workspace. Use fictional terms only.

| Surface | Public demo behavior |
| --- | --- |
| HTTP | Serves the built dashboard and accepts JSON POSTs only at `/api/validate` and `/api/payment`. Workspace reads, writes, PDF uploads and extraction are unavailable. |
| Java gRPC | Registers only validation and BigDecimal payment calculation on an ephemeral loopback port. |
| Dependencies | Starts without opening a database or initializing Gemini. The preview runs one container with a read-only filesystem and no credentials. |
| Request limits | Limits API bodies to 4 KiB, bounds HTTP headers, connections, worker queue and I/O time, and sets a two-second gRPC deadline. An instance shares a burst of 60 API requests and recovers five per second. Excess requests receive HTTP 429 with `Retry-After`. |
| Browser checks | Requires the configured Host, verifies Origin when present and requires the `X-Dashboard` header on API calls. The header is public. The server ignores forwarded Host and Origin headers. |

The public mode needs no paid services or API quota. To prepare a hosted instance
in Step 8.4, set `CONTRACTIQ_PUBLIC_ORIGIN` to its exact HTTPS origin, with no
trailing slash. The Docker image defaults to `CONTRACTIQ_MODE=public-demo` and
requires this origin at startup. The local Compose stack selects `local` explicitly.
The public container listens on `PORT` if set, or port 5180 otherwise. Put it behind
the hosting provider's HTTPS ingress, preserve the public `Host` header, and route
only the HTTP listener. Do not attach PostgreSQL or provide a Gemini key. Verify
the canonical URL and blocked routes through the ingress before sharing the link.
The rate limit is per instance and shared among visitors. Volumetric traffic controls
depend on the hosting ingress.

The preview uses the same CPU and memory limits as a Render Free web service.
The server runs a zero-revenue synthetic payment through the Java gRPC service
before opening the HTTP port. This initializes JSON handling, validation and
decimal arithmetic before the first visitor arrives. [Render compute plans](https://render.com/docs/compute-plans#web-service-plans)

For Render, use one Free web service with the Docker runtime, the `main` branch,
and the root `Dockerfile`. Set `CONTRACTIQ_PUBLIC_ORIGIN` to the service's
assigned `https://…onrender.com` URL and use `/` for the HTTP health check.
Render supplies `PORT`, terminates TLS and redirects HTTP to HTTPS. Free services
can spin down after inactivity. [Render web services](https://render.com/docs/web-services)

Run the public browser check with the preview running. It covers the sample flow,
including live Java validation and payment, plus a reload that resets changes.

```powershell
$env:DASHBOARD_PUBLIC_DEMO = 'true'
try {
    npm.cmd --prefix dashboard test -- demo.spec.ts
} finally {
    Remove-Item Env:DASHBOARD_PUBLIC_DEMO -ErrorAction SilentlyContinue
}
docker compose -f compose.demo.yaml down
```

### How it works

The [Java web adapter](src/main/java/io/github/rahulmirashi/contracts/DashboardServer.java)
serves the Vite build and a same-origin API on loopback port 5173. It starts
the existing gRPC service on port 50051 and calls it with the generated Java
client. PDF uploads use binary request bodies. JSON requests use Protobuf field
names, and decimal amounts cross the browser boundary as strings. A read-only
query in ContractStore supplies latest contract versions and the 500 most recent
audit rows. Refresh the workspace to see changes made by another client.

- **Overview and contracts** count one latest version per contract. Search by
  partner or ID, filter by decision, inspect a version or record its final
  review. Revising the latest terms creates a new pending version.
- **New contract** accepts manual terms or a local PDF preview. To enable the
  optional Gemini action, set `GEMINI_API_KEY` in the Java server session before
  starting Maven as described in [Gemini extraction](#gemini-extraction-explicit-opt-in).
  Keep keys out of frontend files and Vite settings. Only confirming extraction
  sends page text to the provider. The editor displays citations for the original
  draft. Saving persists the terms, leaving the PDF and citations out of storage.
- **Payments** uses the Java calculator with manual terms or a saved contract.
- **AI usage** separates simulated test rows from service requests and displays
  token coverage, latency, retries and estimated cost. The overview excludes
  simulated requests. The free-tier estimate does not check the billing account.

Without the database helper or database environment variables, manual estimates
and local PDF preview still work. Storage and history require PostgreSQL. There
is no authentication. Keep the listeners on loopback and use synthetic PDFs only.

### Browser checks

Run `mvn verify` to generate the synthetic PDF before starting the dashboard.
With the dashboard running, use another terminal with Chrome installed.

```powershell
npm.cmd --prefix dashboard test
```

The default browser tests simulate Gemini and skip live extraction. To include contract writes,
set `$env:DASHBOARD_DB_TEST = 'true'` in the test terminal before running them.
This leaves a synthetic contract with an approved first version and a pending
revision in the dashboard server's database.

### Optional live dashboard check

Start the dashboard with PostgreSQL and a free-tier Gemini key in the server
terminal. Use the masked prompt in [Gemini extraction](#gemini-extraction-explicit-opt-in)
before launching the dashboard. Restart any existing dashboard without a key.
The live check expects the default model, `gemini-3.5-flash`.

Run this in a second PowerShell terminal from the repository root. The test
uses Chrome, consumes Gemini quota and writes an audit row. It does not save
a contract. Keep the key in the first terminal only.

```powershell
$env:DASHBOARD_LIVE_TEST = 'true'
try {
    npm.cmd --prefix dashboard test -- live.spec.ts --headed
} finally {
    Remove-Item Env:DASHBOARD_LIVE_TEST -ErrorAction SilentlyContinue
}
```

[The test](dashboard/tests/live.spec.ts) checks the three synthetic pages
before sending their text to Gemini, verifies all six form fields and clicks
each citation to check the highlighted quote. It also checks for a fresh
PostgreSQL audit record. One verified run returned six citations, zero validation
issues and 370 tokens in 10.07 seconds of extraction time, with no retries.
These measurements describe one request. The demo workspace uses fictional data.

## Run locally

Use a JDK with Java 17 support and Maven 3.9+. Run commands from the directory containing
`pom.xml`. The first build downloads dependencies and the native Protobuf tools.

```powershell
mvn clean verify
```

Maven generates Java messages and gRPC stubs under `target/generated-sources/protobuf`.
The integration test starts a temporary server on an available loopback port.

In one PowerShell terminal, start the server:

```powershell
mvn compile exec:java "-Dexec.mainClass=io.github.rahulmirashi.contracts.ContractServer"
```

In another terminal in the same folder, run the demo:

```powershell
mvn exec:java "-Dexec.mainClass=io.github.rahulmirashi.contracts.DemoClient"
```

Expected output from the client:

```text
Share 6500 bps: valid=true
Share 10500 bps: valid=false
  revenue_share_bps: Use 0 to 10000 basis points.
  end_date: End date must be on or after the start date.
USD 100000.00: partner 65000.00, platform 35000.00
```

Stop the server with Ctrl+C. This demo uses plaintext on 127.0.0.1:50051.
Keep it local and use synthetic data only.

## API

[contracts.proto](src/main/proto/contracts/v1/contracts.proto) defines eight unary RPCs including
`contracts.v1.ContractService/ValidateTerms`. A successful RPC can return invalid terms.
The response includes a validity flag and a list of field names and messages.

| Field | Rule for this demo |
| --- | --- |
| partner_name | Required, including at least one non-whitespace character |
| revenue_share_bps | Explicit integer from 0 to 10000. 100 basis points equal 1%. |
| currency | Uppercase currency recognised by the JDK with defined fraction digits |
| start_date, end_date | Calendar dates in YYYY-MM-DD format, end date inclusive |
| payment_frequency | Monthly or quarterly |

These are sample business rules. A passing result says nothing about whether a document
was interpreted correctly or a payment has been authorised.

## PDF ingestion

Run `mvn clean verify` to generate a synthetic three-page fixture at
`target/example-contract.pdf`. Start ContractServer as above, then in terminal 2 run:

```powershell
mvn exec:java "-Dexec.mainClass=io.github.rahulmirashi.contracts.PdfClient" "-Dexec.args=target/example-contract.pdf"
```

[PdfClient](src/main/java/io/github/rahulmirashi/contracts/PdfClient.java) reads a local
file and sends its bytes to IngestPdf. The server never opens a client-supplied path.
[PdfIngestor](src/main/java/io/github/rahulmirashi/contracts/PdfIngestor.java) uses Apache
PDFBox to extract text in one pass. Each page retains its one-based source number.
A page with no text returns an empty string, shown by the client as [No extractable text].
The sample's 65% clause is on page 3 after a blank page.

| gRPC status | Meaning |
| --- | --- |
| INVALID_ARGUMENT | Empty upload or unreadable PDF |
| FAILED_PRECONDITION | Encrypted file or no extractable text in the whole document |
| RESOURCE_EXHAUSTED | Over 8 MiB, 100 pages or 500,000 UTF-16 code units of extracted output including separators |

The RPC requires no database. It does not save the file, interpret clauses, run OCR
or call an AI provider. The CLI prints document text. Check the original for columns,
tables and missing text. Use only trusted synthetic documents on localhost. These
limits do not bound all parser memory or CPU usage.

## Gemini extraction (explicit opt-in)

`IngestPdf` stays local. The separate `ExtractTerms` call runs PDFBox on the server
and sends **all extracted page text and page numbers** to Google's Gemini Developer
API. Use only synthetic documents in this local demo. The CLI prints proposed terms
and excerpts. The service does not store drafts or approve contracts automatically.

1. Run `mvn clean verify` to generate `target/gemini-demo.pdf`. Tests use a loopback
   HTTP fixture and never need a Google account. The sample contains a 65.25% share,
   a blank page, a currency, monthly payments and two dates.
2. In a dedicated PowerShell 7 terminal, supply your own Gemini API key at the
   masked prompt. Never put it in source, shell history or the client. A live call
   may incur charges. Stop any previous server on port 50051 first.

```powershell
$env:GEMINI_API_KEY = Read-Host "Personal Gemini API key" -MaskInput
try {
    mvn exec:java "-Dexec.mainClass=io.github.rahulmirashi.contracts.ContractServer"
} finally {
    Remove-Item Env:GEMINI_API_KEY -ErrorAction SilentlyContinue
}
```

3. In a second terminal run:

```powershell
mvn exec:java "-Dexec.mainClass=io.github.rahulmirashi.contracts.PdfClient" "-Dexec.args=target/gemini-demo.pdf --gemini"
```

Gemini calls have a shared 120-second budget. HTTP 503 triggers at most two retries
after 1 and 2 seconds, respecting numeric Retry-After delays. Timeouts and quota
errors are returned without retrying. The CLI allows 135 seconds for the full RPC.

The server defaults to `gemini-3.5-flash` with `LOW` thinking. To try another
schema-capable model, set `$env:GEMINI_MODEL = 'gemini-3.8-flash'` before starting
the server. Other models use their own thinking defaults. Remove the override with
`Remove-Item Env:GEMINI_MODEL -ErrorAction SilentlyContinue` and restart to restore
the demo settings. Use a free-tier project for this demo. Live requests use quota.
Without a key the extraction RPC returns FAILED_PRECONDITION. PostgreSQL is optional.
Only use the server on a trusted local machine. Any local client can invoke the RPC
while the key is configured.

[GeminiClient](src/main/java/io/github/rahulmirashi/contracts/GeminiClient.java)
uses generateContent with a JSON schema. Each field is null or an exact value,
page and short source quote. [DraftMapper](src/main/java/io/github/rahulmirashi/contracts/DraftMapper.java)
checks quote and value presence, converts literal percentages to basis points and
normalises supported dates (ISO, 1 January 2026 or January 1, 2026) and frequencies.
Only a single partner, explicit currency codes, monthly or quarterly terms and
percentages with up to two fractional digits are supported. Missing evidence leaves
a field unset for TermsValidator to flag. The model may still misinterpret a real
quote or overlook conflicting clauses. Check the original before saving any draft.

### Optional live verification

With `GEMINI_API_KEY` set in the current PowerShell session, run the following
command from the repository root. It starts a temporary local server using the
same model settings as the demo and sends only synthetic page text to Gemini.

```powershell
mvn test "-Dtest=GeminiExtractionTest#liveSyntheticExtraction" "-DliveGemini=true"
```

The test checks all six terms for Example Music, including 65.25% (6,525 basis
points), USD and monthly payments, and verifies citations on pages 1 and 3.
Normal builds skip this live call. A successful sample does not establish accuracy
on other contracts or guarantee provider availability.

For a single direct request without PDFBox or gRPC, run
`.\scripts\probe-gemini.ps1`. The probe expects EUR and reports HTTP timing.
It defaults to Gemini 3.5 Flash with LOW thinking. Use `-Model gemini-3.8-flash`
to compare models, `-LowThinking:$false` for provider defaults or `-JsonOnly`
to omit the schema.

## AI usage and extraction audit

Start the local PostgreSQL helper **in the server terminal** before starting
`ContractServer`. The server applies the [schema](src/main/resources/db/schema.sql)
at startup. Without `CONTRACT_DB_URL`, extraction still works and no audit is saved.
The direct PowerShell probe bypasses the service and its audit.

For an offline check with a simulated Gemini provider and real local PostgreSQL,
use these commands from PowerShell 7. The test writes synthetic audit rows.

```powershell
./scripts/database.ps1
$env:CONTRACT_DB_TEST = 'true'
mvn clean verify
```

With those settings, the optional live test above also logs its synthetic request.
Only run it if you want to use Gemini quota. Stop the local database with
`./scripts/database.ps1 stop` after stopping the server.

Each `ExtractTerms` call writes one row to `contracts.extraction_audit` and one
row per outbound request to `contracts.gemini_attempts` in a single transaction.
The extraction UUID links the rows. The audit excludes document text, PDF bytes,
prompts, raw replies, quotes, credentials and error messages. It records counts
of accepted evidence and validation issues. A valid draft still needs human review.

- `VALID` means the draft passed local validation. `NEEDS_REVIEW` means the RPC
  returned a draft with validation issues. `FAILED` includes the gRPC error code.
- Extraction latency includes PDF processing, requests, retry delays and validation.
  It excludes the database write. Attempt latency measures the HTTP call only.
  A missing HTTP status means no response was received.
- Token totals sum reported [Gemini usage metadata](https://ai.google.dev/api/generate-content).
  Compare `attempts_with_totals` with `attempt_count` to spot partial reporting.
  Cached tokens are already part of the prompt. Missing usage metadata stays null.
  Within a reported usage object, omitted thinking and cached counts default to zero.
- The free-tier estimate assumes zero USD and does not check billing or quota.
  For an optional cost comparison, populate `contracts.ai_reference_rates` with
  the exact model ID and verified input and output USD rates per million tokens.
  Each extraction saves the rates in effect at write time. The comparison uses
  prompt tokens at the input rate and candidate plus thinking tokens at the output
  rate. It stays null for missing rates, incomplete counts or cached input.
  Requests rejected before dispatch cost zero. No rates are preloaded.
- A database write failure emits a warning with the extraction UUID. The service
  preserves the extraction result and does not repeat the Gemini call. There is
  no recovery queue for missed writes.

Inspect recent extractions in PostgreSQL with this query.

```sql
SELECT started_at, extraction_id, model, outcome, grpc_code, latency_ms,
       attempt_count, retries, attempts_with_totals, prompt_tokens,
       candidate_tokens, thinking_tokens, cached_tokens, total_tokens,
       estimated_free_tier_usd, estimated_reference_usd
FROM contracts.extraction_usage
ORDER BY started_at DESC
LIMIT 20;
```

### Verify a live extraction

The integration tests use model names beginning with `gemini-test-` for simulated
audit rows. To inspect the latest extraction using the default model, join its
summary to the individual HTTP attempts. Read the extraction latency and retry
count once per extraction, even when the query returns several attempts.

```sql
WITH latest AS (
    SELECT * FROM contracts.extraction_usage
    WHERE model = 'gemini-3.5-flash'
    ORDER BY started_at DESC
    LIMIT 1
)
SELECT u.started_at, u.outcome, u.evidence_count, u.violation_count,
       u.latency_ms AS extraction_ms, u.retries, u.estimated_free_tier_usd,
       g.attempt_no, g.http_status, g.latency_ms AS http_ms,
       g.prompt_tokens, g.candidate_tokens, g.thinking_tokens, g.total_tokens
FROM latest u
LEFT JOIN contracts.gemini_attempts g USING (extraction_id)
ORDER BY g.attempt_no;
```

In one live run against the synthetic PDF, Gemini 3.5 Flash returned HTTP 200 on
the first attempt. PostgreSQL recorded 184 prompt tokens and 169 candidate tokens
(353 total), six accepted citations and zero validation issues. The HTTP call took
27,260 ms of the 27,406 ms extraction. The free-tier estimate was USD 0.00.
Timing and token counts vary between runs.

## Payment estimates

`CalculatePayment` takes validated contract terms and eligible revenue for one period.
Supply a non-negative plain decimal string in the contract currency, up to 32 characters.
No commas, signs or exponents are accepted. Extra fractional places are rejected even
when zero. Invalid requests return gRPC INVALID_ARGUMENT.

[PaymentCalculator](src/main/java/io/github/rahulmirashi/contracts/PaymentCalculator.java)
uses BigDecimal throughout. For 6500 basis points and USD 100000.00:

1. Convert 6500 basis points to 0.6500 by moving the decimal point four places left.
2. Multiply by revenue and round once to the currency scale using HALF_EVEN.
   The partner gets USD 65000.00.
3. Subtract the partner amount from revenue. The platform gets USD 35000.00.

At a 50% share, USD 0.01 gives the partner USD 0.00 and USD 0.03 gives USD 0.02.
These ties go to the nearest even cent. The platform receives the exact remainder.
The currency scale comes from Java Currency (JPY 0, USD 2, KWD 3).

This demo assumes eligible revenue is already supplied for the correct period.
It validates dates and frequency but does not calculate eligibility, prorate, apply
taxes, convert currencies, handle refunds or transfer funds.

## PostgreSQL contract history

For the isolated Windows demo, use PowerShell 7 and PostgreSQL 17 binaries.
Run from the repository root in terminal 1:

```powershell
./scripts/database.ps1
$env:CONTRACT_DB_TEST = 'true'
mvn clean verify
mvn exec:java "-Dexec.mainClass=io.github.rahulmirashi.contracts.ContractServer"
```

The [helper](scripts/database.ps1) starts a separate cluster on 127.0.0.1:55432,
generates a local password, and sets environment variables in that terminal.
Use -Bin to specify a different PostgreSQL bin directory. The private/ folder
contains the password and database files. Keep it private and out of Git.
The local demo account owns the cluster. Only use synthetic data.
Integration tests are opt-in and leave synthetic contracts in the configured database.

In terminal 2, create an example, revise the share from 65% to 70%, and approve version 2:

```powershell
mvn exec:java "-Dexec.mainClass=io.github.rahulmirashi.contracts.StorageDemo"
# Replace UUID with the printed contract_id to fetch the latest version.
mvn exec:java "-Dexec.mainClass=io.github.rahulmirashi.contracts.StorageDemo" "-Dexec.args=UUID"
```

Stop the Java server with Ctrl+C, then run `./scripts/database.ps1 stop`.
Run the helper again before restarting the server in a new terminal.
For a dedicated external development database set CONTRACT_DB_URL (JDBC URL),
CONTRACT_DB_USER and CONTRACT_DB_PASSWORD instead. The startup account needs
permission to initialise the [schema](src/main/resources/db/schema.sql).
Without CONTRACT_DB_URL only storage RPCs are disabled.

| RPC | Behaviour |
| --- | --- |
| CreateContract | Validate and store terms under a new UUID at version 1. |
| GetContract | Supply contract_id and optionally version. Zero selects latest. |
| ReviseContract | Supply base ID, positive version and complete replacement terms. A stale base returns ABORTED. |
| ReviewContract | Record one APPROVED or REJECTED decision per exact version. A second review returns ALREADY_EXISTS. |

[ContractStore](src/main/java/io/github/rahulmirashi/contracts/ContractStore.java)
uses parameterised JDBC statements. Each write and read-back share one transaction.
The composite primary key prevents two editors from claiming the same version.
The review foreign key binds the decision to one snapshot. A new version starts
pending. Reviewer names are supplied by the caller without identity verification.
Payment estimates remain independent of stored approvals.

```sql
SELECT v.contract_id, v.version, v.partner_name, v.revenue_share_bps,
       COALESCE(r.decision, 'PENDING') AS status
FROM contracts.contract_versions v
LEFT JOIN contracts.reviews r USING (contract_id, version)
ORDER BY v.contract_id, v.version;
```

## Code map

- [ContractServer](src/main/java/io/github/rahulmirashi/contracts/ContractServer.java) handles transport.
- [TermsValidator](src/main/java/io/github/rahulmirashi/contracts/TermsValidator.java) applies deterministic rules.
- [ExtractionAudit](src/main/java/io/github/rahulmirashi/contracts/ExtractionAudit.java) collects per-request metrics.
- [ContractStore](src/main/java/io/github/rahulmirashi/contracts/ContractStore.java) writes the audit and its attempts together.
- [DemoClient](src/main/java/io/github/rahulmirashi/contracts/DemoClient.java) uses a generated blocking stub.
- [ContractServiceTest](src/test/java/io/github/rahulmirashi/contracts/ContractServiceTest.java) covers field rules and the network round trip.

## Continuous integration

The [verification workflow](.github/workflows/verify.yml) runs on pushes to
main, pull requests and manual dispatch. It checks the Java service against
PostgreSQL 17, builds the React frontend and Java runtime in Docker, and runs
Chrome tests against the Compose stack with synthetic contract writes enabled.
It also runs the recruiter flow against the isolated public demo container.
Live Gemini tests stay off. The workflow only tests the application and has
read-only repository permissions.

## Next milestones

Deploy the restricted recruiter demo on a free tier and verify its HTTPS ingress.
Then add a bounded AI reviewer and prepare the portfolio and CV presentation.
