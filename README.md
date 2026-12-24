# Contract Intelligence gRPC

A Java service that checks proposed commercial terms before a person reviews them.
It validates structured inputs and estimates the partner and platform shares of revenue.
It uses synthetic examples, keeps no records and makes no external AI calls.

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

[contracts.proto](src/main/proto/contracts/v1/contracts.proto) defines two unary RPCs. The first is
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

## Code map

- [ContractServer](src/main/java/io/github/rahulmirashi/contracts/ContractServer.java) handles transport.
- [TermsValidator](src/main/java/io/github/rahulmirashi/contracts/TermsValidator.java) applies deterministic rules.
- [DemoClient](src/main/java/io/github/rahulmirashi/contracts/DemoClient.java) uses a generated blocking stub.
- [ContractServiceTest](src/test/java/io/github/rahulmirashi/contracts/ContractServiceTest.java) covers field rules and the network round trip.

## Next milestones


1. Persist versioned terms and review decisions in PostgreSQL.
2. Extract proposed fields from synthetic contracts, preserving source evidence and missing values.
3. Add a review interface, containerised local setup and continuous integration.
