<div align="center">
  <h1>📧 VoiceAI Contact Email Backend</h1>
  <p>A robust Spring Boot backend designed for processing and dispatching professional contact form emails.</p>
</div>

---

## 📌 Features

- **Dynamic MimeMessage Generation:** Automatically builds polished HTML email boilerplates directly from internal templates.
- **Smart Reply-To Routing:** Formats strict email validations allowing client replies to seamlessly route to the customer (e.g., `<username>@domain.com`).
- **Data Safety:** Handles partial/empty form inputs gracefully, substituting missing text with `N/A`.
- **Environment Isolation:** Relies entirely on `.env` variables ensuring no static credentials exist natively within the repository.

---

## 🛠 Tech Stack
- **Java 17**
- **Spring Boot 3.2.4**
- **Spring Mail (JavaMailSender)**
- **Maven**
- **io.github.cdimascio:dotenv-java**

---

## 🚦 Endpoints

### 1. Simple Contact
`POST /api/contact/simple`

Handles lightweight contact inquiries.

**Request Payload:** 
```json
{
  "name": "User Name",
  "email": "user@example.com",
  "company": "Company Name",
  "message": "Message text..."
}
```

### 2. Enhanced Inquiry
`POST /api/contact/enhanced`

Handles complex interactions requesting specific AI integrations. 

**Request Payload:** 
```json
{
  "name": "Test User",
  "email": "test@example.com",
  "company": "Test Company",
  "message": "This is a test message",
  "primaryGoal": "Automation",
  "agentTypes": ["AI Chatbot"]
}
```

---

## ⚙️ Setup and Configuration

1. **Clone the repository and enter the internal directory:**
   ```bash
   cd backend
   ```

2. **Configure your environment setup:**
   Create `.env` from the example if the local file does not exist:
   ```bash
   test -f .env || cp .env.example .env
   ```

3. **Populate the `.env` variables:**
   ```properties
   SMTP_HOST=smtp.gmail.com
   SMTP_PORT=587
   EMAIL_USER=your_gmail_address@gmail.com
   EMAIL_PASS=your_google_app_password
   RECEIVER_EMAIL=your_receiver_email@domain.com
   ```

---

## 🚀 Running Locally

### Existing VoiceAI database on macOS

The existing `voiceai` database runs in Postgres.app on loopback port `55432`. Port `5432` may belong to another PostgreSQL instance. To start the existing cluster if it is stopped, run:

```sh
pg_bin=/Applications/Postgres.app/Contents/Versions/18/bin
pg_data="$HOME/Library/Application Support/Postgres/var-18"
"$pg_bin/pg_ctl" -D "$pg_data" status ||
  "$pg_bin/pg_ctl" -D "$pg_data" -l "$HOME/Library/Logs/voiceai-postgres.log" \
    -o "-p 55432 -h 127.0.0.1" -w start
"$pg_bin/psql" -X -w -h 127.0.0.1 -p 55432 -d voiceai \
  -c 'select current_database(), current_user;'
```

Add the following settings to the existing ignored `backend/.env`. Keep the current provider keys. Replace the role placeholder with the `current_user` from the query above.

```dotenv
DB_HOST=127.0.0.1
DB_PORT=55432
DB_NAME=voiceai
DB_USER=<existing database role>
DB_PASS=
server.address=127.0.0.1
TTS_PRECACHE_ENABLED=false
```

The backend main class loads `.env` when Maven launches from `backend/`. If a shell exports stale `DB_*` settings or `SPRING_DATASOURCE_*` overrides, unset them before starting. `TTS_PRECACHE_ENABLED=false` skips the optional legacy TTS warm-up and leaves real-time speech available. Flyway still validates the database at startup.

From the repository root, start the backend:

```bash
cd backend
mvn spring-boot:run
```

From the repository root in a second terminal, start the frontend:

```sh
cd frontend
NODE_OPTIONS=--dns-result-order=ipv4first npm run dev -- --host 127.0.0.1
```

Open the [local agent workspace](http://127.0.0.1:8080/workspace). The backend REST API is on `http://127.0.0.1:8081`.

### OpenRouter output budgets

Set these optional variables in `backend/.env` or in the backend process environment. Spring command-line overrides take precedence, then process environment values, then dotenv file values, then the defaults shown here. The existing file-first rule for locally replaced provider keys applies to credentials only.

| Variable | Default | Accepted range | Used for |
|---|---:|---:|---|
| `OPENROUTER_MAX_TOKENS` | 256 | 16–4096 | Real-time replies and translated opening greetings |
| `OPENROUTER_CLASSIFIER_MAX_TOKENS` | 64 | 16–256 | Semantic conversation intent classification |
| `OPENROUTER_LEGACY_MAX_TOKENS` | 256 | 64–4096 | Legacy clinic extraction, department classification, and response formatting |

These are output budgets sent as `max_tokens` to OpenRouter. Conversation history remains available to the model. Invalid budgets stop backend startup with a configuration error. Structured server warnings identify the request type, cap, status, and any safe provider limit details. The browser receives categorized messages without upstream diagnostic fields.
