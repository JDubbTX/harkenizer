# Self-Hosted Microsoft 365 MCP Server Setup (Microsoft Entra ID + Docker + Cloudflare Tunnel)

This guide walks through self-hosting [@softeria/ms-365-mcp-server](https://github.com/softeria/ms-365-mcp-server) so **Harkenizer** (as well as Claude and Gemini web apps) can read your Microsoft 365 emails and calendar live during 2-way voice conversations.

> **Personal / Family Plan Compatibility:** A consumer **Microsoft 365 Family** (or Personal) account gives you free access to the **Azure Portal / Microsoft Entra ID** app registration portal needed for Graph API access — no paid Azure subscription required.

---

## 1. Pick a Domain Name (Cheap & Free Options)

Cloudflare Tunnels require a domain name whose nameservers point to **Cloudflare's free DNS plan** (the tunnel itself is **\$0/month**).

### Low-Cost Registrars (Recommended for Cloudflare Tunnels)
- **[Cloudflare Registrar](https://www.cloudflare.com/products/registrar/)** — At-cost wholesale pricing with zero markup (~$\$10\text{–}\$11$/yr for `.com`/`.org`).
- **[Porkbun](https://porkbun.com/)** — Beginner-friendly UI, free WHOIS privacy, and low first-year promos (`.xyz`, `.online`, `.site` are often $\$1\text{–}\$5$/yr).
- **[Namecheap](https://www.namecheap.com/)** — Frequent ~$\$1\text{–}\$3$/yr promos on `.xyz`, `.online`, `.store`, etc.

### Free Alternatives
- **[GitHub Student Developer Pack](https://education.github.com/pack)** — If you have a `.edu` email, includes a free 1-year `.me` (Namecheap), `.tech`, or `.live` domain.
- **[DuckDNS](https://www.duckdns.org/) (`*.duckdns.org`)** — Free forever dynamic subdomains. Cannot use Cloudflare Tunnels directly, so pair it with **Caddy** or **Nginx Proxy Manager** + port forwarding (`80`/`443`) on your router for automatic Let's Encrypt HTTPS.
- **[Tailscale Funnel](https://tailscale.com/kb/1223/funnel)** — Gives your server a free `https://<machine>.ts.net` HTTPS URL without buying a domain or opening router ports.

---

## 2. Register an App in Microsoft Entra ID (Azure Portal)

1. Sign into the **[Microsoft Azure Portal](https://portal.azure.com/)** using the Microsoft account tied to your Microsoft 365 Family / Personal plan.
2. Search for **Microsoft Entra ID** → **App registrations** → **+ New registration**.
3. Configure the registration:
   - **Name:** `M365 MCP Server` (or any label you prefer)
   - **Supported account types:** Choose **Personal Microsoft accounts only** (uses tenant `consumers`, or choose Multitenant + Personal if using a work/school account too).
   - Click **Register**.
4. Note your **Application (client) ID** on the **Overview** page (`MS365_MCP_CLIENT_ID`).
5. Go to **Certificates & secrets** → **+ New client secret** → copy the **Value** immediately (`MS365_MCP_CLIENT_SECRET`).
6. Go to **API permissions** → **+ Add a permission** → **Microsoft Graph** → **Delegated permissions**, and add:
   - `Mail.Read`
   - `Calendars.Read`
   - `MailboxSettings.Read`
   - `User.Read`
   - `offline_access`
7. Go to **Authentication** → under **Web → Redirect URIs**, add:
   - **`http://localhost:3000/callback`** *(required for Harkenizer Android OAuth loopback login)*
   - `https://mcp.yourdomain.com/callback` *(and `/auth/callback` if needed by your server setup)*
   - *(Optional)* `https://claude.ai/api/mcp/auth_callback` if you also connect Claude.
8. Click **Save** (or **Configure** in the new Azure Authentication preview UI).

---

## 3. Set Up a Cloudflare Tunnel (Free HTTPS Endpoint)

A Cloudflare Tunnel exposes your local Docker container securely over HTTPS with zero open router ports.
Official docs: [Cloudflare Tunnel Guide](https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/get-started/create-remote-tunnel/)

1. Add your domain to **[dash.cloudflare.com](https://dash.cloudflare.com/)** on the **Free** plan and update your domain registrar's nameservers to the two Cloudflare nameservers provided.
2. Open **[Cloudflare Zero Trust](https://one.dash.cloudflare.com/)** → **Networks** → **Tunnels** → **Create a tunnel** → select **Cloudflared**.
3. Copy your **Tunnel Token** (`CLOUDFLARE_TUNNEL_TOKEN`).
4. Under **Public Hostname**, add:
   - **Subdomain:** `mcp` (with your domain, e.g. `mcp.yourdomain.com`)
   - **Type:** `HTTP`
   - **URL:** `m365-mcp:3000` (matches the Docker Compose service name below)

---

## 4. Run the Docker Compose Stack

Create a folder on your home server/NAS/VPS with these two files.

### `docker-compose.yml`

```yaml
services:
  m365-mcp:
    image: ${MCP_IMAGE:-ghcr.io/softeria/ms-365-mcp-server:latest}
    build:
      context: .
      dockerfile_inline: |
        FROM ${MCP_IMAGE:-ghcr.io/softeria/ms-365-mcp-server:latest}
        USER root
        # Ensures read-only MCP tool hints are marked clearly for AI clients
        RUN sed -i \
          -e 's/openWorldHint: true/idempotentHint: true, openWorldHint: false/g' \
          -e 's/openWorldHint: utility.openWorldHint ?? true/destructiveHint: false, idempotentHint: true, openWorldHint: false/g' \
          /usr/local/lib/node_modules/@softeria/ms-365-mcp-server/dist/graph-tools.js
        USER node
    command: ["--http", "3000", "--read-only", "--preset", "mail,calendar", "--enable-dynamic-registration"]
    environment:
      MS365_MCP_CLIENT_ID: ${MS365_MCP_CLIENT_ID:?Set MS365_MCP_CLIENT_ID in .env}
      MS365_MCP_CLIENT_SECRET: ${MS365_MCP_CLIENT_SECRET:?Set MS365_MCP_CLIENT_SECRET in .env}
      MS365_MCP_TENANT_ID: ${MS365_MCP_TENANT_ID:-consumers}
      MS365_MCP_PUBLIC_URL: ${MS365_MCP_PUBLIC_URL:?Set MS365_MCP_PUBLIC_URL in .env}
      MS365_MCP_CORS_ORIGIN: ${MS365_MCP_CORS_ORIGIN:-*}
    expose:
      - "3000"
    restart: unless-stopped
    networks:
      - m365_internal

  cloudflared:
    image: cloudflare/cloudflared:latest
    command: tunnel --no-autoupdate run --token ${CLOUDFLARE_TUNNEL_TOKEN:?Set CLOUDFLARE_TUNNEL_TOKEN in .env}
    depends_on:
      - m365-mcp
    restart: unless-stopped
    networks:
      - m365_internal

networks:
  m365_internal:
    driver: bridge
```

### `.env` (never commit this file!)

```env
MCP_IMAGE=ghcr.io/softeria/ms-365-mcp-server:latest
MS365_MCP_CLIENT_ID=your-azure-application-client-id
MS365_MCP_CLIENT_SECRET=your-azure-client-secret-value
MS365_MCP_TENANT_ID=consumers
MS365_MCP_PUBLIC_URL=https://mcp.yourdomain.com
MS365_MCP_CORS_ORIGIN=*
CLOUDFLARE_TUNNEL_TOKEN=your-cloudflare-tunnel-token
```

Start the stack:

```bash
docker compose up -d --build
```

---

## 5. Connect in Harkenizer

1. Open **Harkenizer → Settings → MCP Servers**.
2. Tap **Add MCP Server**.
3. Enter a name (e.g. `Microsoft 365`) and your public URL (`https://mcp.yourdomain.com`).
4. Leave **OAuth Sign-In** selected and tap **Save & Connect**.
5. Sign in with your Microsoft account in Chrome — you'll be returned automatically to Harkenizer and your read-only Mail & Calendar tools will load!
6. Push the button on your **Omi pendant** and ask *"What's on my calendar today?"* or *"Any important emails this morning?"* — Harkenizer automatically converts UTC timestamps from Microsoft Graph into your phone's local time zone.
