# CreditWise AI

CreditWise AI provides a local customer directory, CSV import for customers and transactions, and a monthly campaign preview. React renders the views. Spring MVC controllers handle HTTP requests, Java services apply business rules, and Spring Data JPA writes to MySQL. Flyway manages the database schema.

## Run locally

Use Java 17, Maven, and Node.js 22.12 or later. Set `JAVA_HOME` to your Java 17 installation if Maven cannot find it. From the project root, build React and package it in the Spring Boot JAR.

```powershell
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
mvn.cmd package
```

For a quick demo with synthetic customers and transactions, start the JAR using the in-memory database. Demo changes reset at restart. Open [CreditWise AI](http://127.0.0.1:8080) and try campaign month **February 2026**.

```powershell
java -jar target/CreditWise-AI-0.0.1-SNAPSHOT.jar --spring.profiles.active=demo
```

For persistent storage, create a MySQL database named `creditwise` and grant a dedicated user access to it. Set the connection variables in the backend terminal before starting Spring Boot. Flyway applies the schema on startup.

```powershell
$env:CREDITWISE_DB_URL = 'jdbc:mysql://localhost:3306/creditwise'
$env:CREDITWISE_DB_USER = 'creditwise'
$env:CREDITWISE_DB_PASSWORD = '<your database password>'
java -jar target/CreditWise-AI-0.0.1-SNAPSHOT.jar
```

If an earlier version is running, stop it with `Ctrl+C` and run the JAR in the same PowerShell session so it inherits your connection variables. The dashboard and API are both served at [http://127.0.0.1:8080](http://127.0.0.1:8080). To use a different port, append `--server.port=8081` and open that port in your browser.

When you launch from the project root, Spring Boot also reads an optional local `.env` file. Copy `.env.example` to `.env` and supply your values. Use one unquoted `NAME=value` entry per line. Set `CREDITWISE_DB_USER` and `CREDITWISE_DB_PASSWORD` in the file or in the backend environment to use MySQL. Environment variables set in the launch terminal take precedence. Keep actual credentials in the Git-ignored `.env` or your deployment's secret store. The tracked `.env.example` contains placeholders.

Campaign emails are simulated by default and appear in **Email history**. To send real email through a Gmail account, enable 2-Step Verification for that account and create a Google App Password. Set these variables in the backend PowerShell session before starting the JAR:

```powershell
$env:CREDITWISE_MAIL_MODE = 'gmail'
$env:GMAIL_USERNAME = 'your-address@gmail.com'
$env:GMAIL_APP_PASSWORD = (Read-Host 'Google App Password' -MaskInput) -replace '\s', ''
java -jar target/CreditWise-AI-0.0.1-SNAPSHOT.jar
```

Use the 16-character Google App Password. In Gmail mode, queued campaign messages are sent to customer addresses with email preferences enabled. **Email history** reports **Accepted by Gmail** when Gmail acknowledges the message. **Test only** identifies simulated messages, and **Recorded (legacy)** identifies older entries with no saved delivery method. Rejected recipients appear separately. A message marked **Needs review** may have reached Gmail and is held for review. Any older messages still queued when Gmail mode starts will also be sent.

During frontend development, you can run Vite separately after starting Spring Boot.

```powershell
cd frontend
npm.cmd run dev
```

Open [the customer directory](http://127.0.0.1:5173). The Vite proxy sends API requests to `127.0.0.1:8080` by default. Set `CREDITWISE_PORT` in both terminals if you use another backend port. The app binds to loopback for local development.

## Bulk add customers

Download the template from the Customers page. Use UTF-8 CSV and one customer per record. Here is an example.

```csv
customer_reference,name,email,date_of_birth,birthday_emails,rewards_emails
CW-1021,Priya Sharma,priya@example.com,1994-02-11,true,false
CW-1022,"Patel, Dev",dev@example.com,1988-07-21,,true
```

Customer references are unique and stored in uppercase. Birth dates use `YYYY-MM-DD`. The last two columns are optional and default to `false`. Upload the file, preview row-level validation results, and confirm to add valid rows. The results include a downloadable report when rows are skipped. Each CSV supports up to 5,000 customers and 2 MB.

## Import transactions and preview a campaign

Add customers before recording their transactions. On **Transactions**, select **Add transaction** to search for an existing customer and save a purchase or refund. For bulk entry, download the CSV template, upload your file, and review the results before confirming.

```csv
transaction_reference,customer_reference,transaction_date,amount
TX-1001,CW-1021,2026-01-05,5200.00
TX-1002,CW-1021,2026-01-20,-200.00
```

References are unique per transaction. The importer flags unknown customers and repeated references. Amounts are INR with up to two decimal places. Use negative amounts for refunds, which reduce spending for the month in which the refund is recorded.

In **Campaigns**, pick a month and select **Preview campaign**. The preview finds birth months and checks birthday email preferences. It classifies net spending for the previous calendar month as low below ₹1,000, mid from ₹1,000 to below ₹5,000, or high at ₹5,000 and above. High-tier customers appear as potential voucher recipients. The preview is read-only.

## Verify

Run `mvn test` from the project root. In `frontend`, run `npm.cmd run build`.

## Run a monthly campaign

Spring Boot schedules the Birthday Email Agent and Voucher Agent at 9:00 a.m. Asia/Kolkata on the first of each month while the application is running. Configure the schedule using `creditwise.campaign.cron` and `creditwise.campaign.zone`. On **Campaigns**, preview a month, then review and confirm **Send birthday emails** or **Send vouchers** independently. After adding customers or transactions, preview the same month and rerun the relevant agent. Each review shows expected additions and the delivery mode. **Run history** lists each agent run and the cumulative totals by month.

Each high-tier customer receives one ₹500 demo voucher per campaign. Vouchers expire at the start of the next month in the campaign time zone. The **Vouchers** page shows active, redeemed, and expired records. A voucher can be redeemed once.

Birthday greetings and reward notifications follow customer email preferences. A background worker processes queued messages, usually within five seconds. In the default test mode, the worker records a simulated result in **Email history**. In Gmail mode, it submits messages through Gmail SMTP. Historical campaigns can create expired voucher records and skip the associated reward emails.

## Enable Gemini orchestration

Set `GEMINI_API_KEY` in the backend process environment before starting the JAR. Use `GEMINI_MODEL` to override the default model, `gemini-3.8-flash`. The two campaign agents can use their own primary model through `GEMINI_CAMPAIGN_MODEL` and an optional second model through `GEMINI_CAMPAIGN_FALLBACK_MODEL`.

Gemini receives the campaign month and aggregate counts. It requests one approved Java tool at a time. It can choose the order of the birthday and spending checks, and each temporary database check failure can be retried once. The final tool runs the same Java transaction used for voucher issuance and email queuing. With a key configured, Gemini also drafts reusable birthday and reward email templates without customer details; Java inserts the customer's name and voucher data locally. When the key is unset, Java selects the tools locally and uses built-in email templates.

Open **Agent activity** to see the latest 100 tool outcomes, grouped by campaign attempt. The page shows whether Java or Gemini chose the tools and identifies the model that completed the run. If Gemini remains unavailable after a 503, times out, or returns an unreadable response, CreditWise tries the configured second campaign model. Java with built-in email templates is the final fallback. Other Gemini errors appear in the timeline so you can resolve them and retry the month.

## Use Chat

Open **Chat** in the sidebar to ask general questions or look up CreditWise birthdays, campaign summaries, and customer spending. Try “Who has a birthday next month?” or “What was the spending tier for CW-1001 in the February 2026 campaign?” Chat uses the backend `GEMINI_API_KEY` and `GEMINI_MODEL`. Gemini receives the current message and up to seven recent exchanges. CreditWise runs the read-only lookups and shows result tables locally. Use **New chat** to clear the conversation.

Set `GEMINI_CHAT_FALLBACK_MODEL` in `.env` to use a second Gemini model for Chat if the primary model remains unavailable after a 503, times out, or returns an unreadable response.

Ask Chat to run or rerun a campaign, add a single customer, or add or update a transaction. Review the details and select **Confirm** or **Cancel**. Campaign reviews show the current estimate and whether email delivery uses live Gmail or test mode. Transaction updates use the existing transaction reference and show the previous and proposed values. Reviews expire after ten minutes.

Ask Chat to **review this month’s demo campaign** to coordinate the Birthday Email Agent and Voucher Agent against the connected database. Choose either agent or both before confirming. Demo voucher and email records are saved for the selected campaign month. The email records are marked simulated at creation and never enter the Gmail queue. If one agent needs attention, you can ask Chat to review a retry for that agent alone.
