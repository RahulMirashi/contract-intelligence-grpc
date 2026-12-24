# Contract Intelligence gRPC

A Java service that checks proposed commercial terms before a person reviews them.
It validates structured inputs and estimates the partner and platform shares of revenue.
It supports optional PostgreSQL history for synthetic examples and makes no external AI calls.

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

[contracts.proto](src/main/proto/contracts/v1/contracts.proto) defines seven unary RPCs including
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
Without CONTRACT_DB_URL only validation and estimation are available.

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
- [DemoClient](src/main/java/io/github/rahulmirashi/contracts/DemoClient.java) uses a generated blocking stub.
- [ContractServiceTest](src/test/java/io/github/rahulmirashi/contracts/ContractServiceTest.java) covers field rules and the network round trip.

## Next milestones

1. Extract proposed fields from synthetic contracts, preserving source evidence and missing values.
2. Add a review interface, containerised local setup and continuous integration.
