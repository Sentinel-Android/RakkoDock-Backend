# RakkoDock WebRTC Backend

Host your own RakkoDock connection service and browser file manager. A Windows PC or Android device runs the [RakkoDock app](https://rakkodock.aditusan.dev/) and shares selected folders. Visitors open a private link in a browser.

The Spring Boot server introduces the two devices and exchanges WebRTC connection details. The hosting device checks file credentials and permissions. Files travel directly between devices when possible, or through an optional TURN relay. **Keep the hosting device awake and RakkoDock running while sharing.**

This guide is for the Java 21 / Spring Boot 4.2.1 backend and RakkoDock 0.2.5. Publishing the source to GitHub is only the first step. A running backend provides the URL you enter in the app.

## Choose a setup

| Where you want to run it | What you need | Start here |
| --- | --- | --- |
| Microsoft Azure | Azure account, JDK 21, Azure CLI. Azure provides an HTTPS address. | [Azure App Service](#azure-app-service) |
| AWS | Lightsail or EC2, a Linux VM and a domain you control | [AWS](#aws) |
| Heroku | Heroku account and a GitHub fork. Heroku provides an HTTPS address. | [Heroku](#heroku) |
| Another cloud or your own server | A Docker host or a Java 21 runtime with HTTPS and WebSocket support | [Other hosts](#other-hosts) |
| Your own computer | JDK 21 or Docker. No cloud account required. | [Local test](#local-test) |

For a first internet deployment without a domain, start with Azure App Service or Heroku. Choose **one** hosting path. Review the price of the selected plan and any IP, network or storage charges before creating resources.

[Settings](#prepare-your-settings) · [First connection](#connect-the-host-and-visitor) · [Troubleshooting](#troubleshooting) · [All variables](#configuration-reference)

**Run one instance.** Rooms and WebSocket connections live in memory. Multiple replicas can route the host and visitor to different rooms. A restart or deployment ends active sessions. No database is required.

Already running the Node.js backend? Read [MIGRATION.md](MIGRATION.md) before changing your deployment.

## Prepare your settings

### Create a host API token

Generate a random token once on your own computer. Use one of these commands in a private terminal. Save the output in a password manager. The backend and the host app need the **same** value.

<details>
<summary>Windows PowerShell</summary>

```powershell
$bytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$rng.Dispose()
[Convert]::ToBase64String($bytes)
```

</details>

<details>
<summary>Linux or macOS</summary>

```sh
openssl rand -hex 32
```

</details>

Anyone with this token can create shares on your backend. Keep it out of Git, screenshots, visitor links and public logs. If it leaks, replace it on the server and on every authorized host.

### Set three values

Create these environment variables in the hosting service you choose below. You can fill in `PUBLIC_ORIGIN` once the provider assigns the app a hostname.

| Name | Value |
| --- | --- |
| `HOST_API_TOKEN` | The private token generated above, at least 24 characters |
| `PUBLIC_ORIGIN` | Your public address, for example `https://files.example.org`. Include the scheme. Omit the trailing slash, paths and query strings. |
| `ICE_SERVERS_JSON` | For a first internet test, use the optional [Cloudflare STUN service](https://developers.cloudflare.com/realtime/turn/) shown below, or substitute your own ICE server list. |

Paste this as **one raw value** into the cloud dashboard. Keep the double quotes inside the JSON. Do not wrap the entire value in extra quotes.

```json
[{"urls":"stun:stun.cloudflare.com:3478"}]
```

STUN helps the devices discover possible network routes. Some networks require a [TURN relay](#turn-relay). You can leave all TURN settings empty for the first test.

### Get the source and build the JAR

Use this step for Azure, a Java host or a local Java test. The Dockerfile and Heroku build the source for you.

Install [Git](https://git-scm.com/downloads) and a [JDK 21](https://adoptium.net/temurin/releases/?version=21). Set `JAVA_HOME` to the JDK installation folder. Check `java -version` and `javac -version`. From a terminal, run these commands.

```sh
git clone https://github.com/Sentinel-Android/RakkoDock-Backend.git
cd RakkoDock-Backend
```

Alternatively, extract the [source ZIP](https://github.com/Sentinel-Android/RakkoDock-Backend/archive/refs/heads/main.zip) and open a terminal in the directory containing `pom.xml`.

| System | Build and test |
| --- | --- |
| Windows PowerShell | `.\mvnw.cmd clean verify` |
| Linux or macOS | `chmod +x mvnw && ./mvnw clean verify` |

The Maven Wrapper downloads Maven and the dependencies on first use. Wait for `BUILD SUCCESS`. The executable file is `target/rakkodock-backend.jar`. The tests generate their own credentials and verify the browser files against [UI-SHA256.txt](UI-SHA256.txt).

## Azure App Service

This path uses a Linux Web App with an embedded Java server. You can start with the default Azure hostname and add a custom domain later.

1. [Build the JAR](#get-the-source-and-build-the-jar) and install the [Azure CLI](https://learn.microsoft.com/cli/azure/install-azure-cli) on the same computer.
2. In the [Azure portal](https://portal.azure.com/), choose **Create a resource → Web App**. Select a subscription, resource group, unique app name and region.
3. Choose **Code**, **Linux**, **Java 21** and **Java SE**. The JAR already includes Tomcat. Select a plan that can run one instance, review the cost and create the app.
4. Open **Overview** and copy the exact **Default domain** Azure assigned. Prefix it with `https://` for `PUBLIC_ORIGIN`. Use the displayed hostname even if it contains a generated suffix.
5. Under **Settings → Environment variables → App settings**, add the [three values](#set-three-values). Apply the changes. Leave the startup command and port at their platform defaults.
6. Enable **HTTPS Only**. Under **Configuration → General settings**, enable **Always On** if the plan offers it. Linux App Service already enables WebSockets. Keep the instance count at one and disable horizontal autoscaling.
7. In the terminal that contains `pom.xml`, sign in and check that the active subscription contains your app. Replace `YOUR_RESOURCE_GROUP` and `YOUR_APP_NAME` with your Azure resource names. The app name is the resource name, without a domain suffix.

```sh
az login
az account show --query name -o tsv
az webapp deploy --resource-group YOUR_RESOURCE_GROUP --name YOUR_APP_NAME --src-path target/rakkodock-backend.jar --type jar
```

Wait for startup, then [verify the service](#verify-the-service). For startup failures, open the app's **Log stream** and check the Java version and environment variable names.

[Microsoft JAR deployment guide](https://learn.microsoft.com/azure/app-service/deploy-zip) · [App settings](https://learn.microsoft.com/azure/app-service/configure-common) · [Linux WebSockets](https://learn.microsoft.com/troubleshoot/azure/app-service/faqs-app-service-linux-new)

## AWS

This example uses one Ubuntu VM with Docker Compose and Caddy. Caddy supplies HTTPS and forwards WebSocket connections. The same steps work on an Ubuntu VPS with a public IP.

### Create the VM

1. In [Amazon Lightsail](https://lightsail.aws.amazon.com/), create a Linux instance using **OS Only → Ubuntu 24.04 LTS**. Select a plan with public IPv4 and enough memory to build a Java application. A VM with at least 2 GB RAM is a practical starting point.
2. Attach a [static IPv4 address](https://docs.aws.amazon.com/lightsail/latest/userguide/lightsail-create-static-ip.html). For EC2, use an Ubuntu instance with an Elastic IP and configure its security group instead of the Lightsail firewall.
3. Allow public inbound **TCP 80 and 443**. Restrict SSH on **TCP 22** to your administrative access path. Leave port 8080 private. If using IPv6, check those firewall rules separately.
4. At your DNS provider, create an **A** record for a subdomain such as `files` pointing to the VM's static IPv4. Wait until the name resolves to this VM. Only add an AAAA record if IPv6 works on the same host.
5. Connect over SSH. Install [Docker Engine and the Compose plugin for Ubuntu](https://docs.docker.com/engine/install/ubuntu/), then run the commands below. Use a fresh directory for this deployment.

```sh
sudo apt-get update
sudo apt-get install -y git
sudo docker compose version
mkdir -p ~/rakkodock
cd ~/rakkodock
git clone https://github.com/Sentinel-Android/RakkoDock-Backend.git source
umask 077
touch backend.env
chmod 600 backend.env
nano backend.env
```

### Configure the containers

In `backend.env` replace the token placeholder and hostname. This file stays outside the cloned repository. The outer single quotes in this example are for Docker Compose's environment file parser.

```dotenv
HOST_API_TOKEN=CHANGE_ME
PUBLIC_ORIGIN=https://files.example.org
ICE_SERVERS_JSON='[{"urls":"stun:stun.cloudflare.com:3478"}]'
```

Save the file. In the same directory as `backend.env`, create `compose.yaml` with this content.

```yaml
services:
  backend:
    build: ./source
    restart: unless-stopped
    env_file:
      - ./backend.env
  caddy:
    image: caddy:2
    restart: unless-stopped
    depends_on:
      - backend
    ports:
      - "80:80"
      - "443:443"
    volumes:
      - ./Caddyfile:/etc/caddy/Caddyfile:ro
      - caddy_data:/data
      - caddy_config:/config
volumes:
  caddy_data:
  caddy_config:
```

Create `Caddyfile` alongside `compose.yaml`. Replace the example domain with your DNS name, without `https://`.

```caddyfile
files.example.org {
    reverse_proxy backend:8080
}
```

Start the service from `~/rakkodock`.

```sh
sudo docker compose config --quiet
sudo docker compose up -d --build
sudo docker compose ps
sudo docker compose logs --tail=60 backend caddy
```

Caddy requests a certificate for your domain. Keep its named volumes between updates. Once the certificate is ready, [verify the service](#verify-the-service). For updates, review the changes, then run `git -C source pull --ff-only` and `sudo docker compose up -d --build`.

[AWS firewall guide](https://docs.aws.amazon.com/lightsail/latest/userguide/amazon-lightsail-firewall-rules-reference.html) · [Caddy automatic HTTPS](https://caddyserver.com/docs/automatic-https) · [WebSocket proxying](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy)

## Heroku

1. Fork [RakkoDock-Backend](https://github.com/Sentinel-Android/RakkoDock-Backend) into your GitHub account so you control which updates go live. If a Linux build reports `Permission denied` for `mvnw`, see [troubleshooting](#troubleshooting).
2. In the [Heroku Dashboard](https://dashboard.heroku.com/apps), select **New → Create new app**. Choose your app name and region.
3. In **Settings → Domains**, copy the exact default HTTPS app URL. Under **Config Vars**, add the [three values](#set-three-values) with that URL as `PUBLIC_ORIGIN`. Let Heroku set `PORT`.
4. Under **Deploy**, choose **GitHub** as the deployment method. Connect your fork, choose `main` under **Manual deploy** and click **Deploy Branch**. A fresh app can detect Java from `pom.xml`. If a classic buildpack is pinned, select `heroku/java`.
5. Under **Resources**, check that one `web` dyno is running. The included [Procfile](Procfile) starts the executable JAR. [Verify the service](#verify-the-service) before enabling optional automatic deploys.

GitHub Actions is optional. Enable **Wait for GitHub checks to pass** only after configuring checks that run on your deployment branch. Every deployment interrupts ongoing shares.

[Spring Boot on Heroku](https://devcenter.heroku.com/articles/deploying-spring-boot-apps-to-heroku) · [GitHub deployment](https://devcenter.heroku.com/articles/github-integration)

## Other hosts

Choose a service that supports a long-running Java process or a Docker container, inbound HTTPS, and WebSocket upgrades. For a Linux VM, follow the [AWS container instructions](#configure-the-containers) after preparing DNS, Docker and the repository as described above.

- **Java 21** — Upload `target/rakkodock-backend.jar`, set the [three values](#set-three-values) in the service environment and start `java -jar rakkodock-backend.jar` from the directory containing the uploaded file.
- **Managed Docker** — Build the included [Dockerfile](Dockerfile) from the repository root. Set the three values at runtime, route HTTP to container port `8080` or the assigned `PORT`, and run one replica.
- **Reverse proxy** — Serve the app at the domain root. Forward HTTP requests and WebSocket upgrades at `/signal` to the same process. Preserve the public host, set `X-Forwarded-Proto` to the original scheme and overwrite untrusted forwarded headers. Allow long-running connections. Keep the internal application port private.

A static website host alone cannot run the signaling service. The backend needs no mounted file library or FTP ports.

## Local test

Use the same computer for the host and browser during this test. On another device, `localhost` points to that device. For a phone-to-PC test over the internet, use the public HTTPS address.

**Java** — [Build the JAR](#get-the-source-and-build-the-jar). Set the following variables in your terminal. Each example creates a temporary local token and displays it once for use in the host app. Run the final Java command from the project root.

**Windows PowerShell**

```powershell
$env:HOST_API_TOKEN = [Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')
$env:PUBLIC_ORIGIN = 'http://localhost:8080'
$env:HOST_API_TOKEN
```

**Linux or macOS**

```sh
export HOST_API_TOKEN="$(openssl rand -hex 32)"
export PUBLIC_ORIGIN=http://localhost:8080
printf '%s\n' "$HOST_API_TOKEN"
```

**Start the server**

```sh
java -jar target/rakkodock-backend.jar --server.address=127.0.0.1
```

**Docker** — From the repository root, copy [.env.example](.env.example) to `.env`. Enter your token and `PUBLIC_ORIGIN=http://localhost:8080`. Leave `PORT=8080` and `ICE_SERVERS_JSON=[]` for this test. Run these commands.

```sh
docker build -t rakkodock-backend .
docker run --rm --env-file .env -p 127.0.0.1:8080:8080 rakkodock-backend
```

Open [local health](http://localhost:8080/health) and [the visitor page](http://localhost:8080/). The standalone JAR reads process environment variables. Docker reads the file because the command explicitly passes `--env-file`.

## Verify the service

Replace `files.example.org` with the hostname you selected. Check each step before moving on.

| Check | Expected result |
| --- | --- |
| Open `https://files.example.org/health` | `{"ok":true}` confirms that the HTTP service is responding. |
| Open `https://files.example.org/` | The RakkoDock connection screen loads. **Offline** is normal before you open a share. |
| Start a share on the host device | The host shows **WebRTC is ready · waiting for a connection**. |
| Open the complete share link on another device | The visitor reaches **Sign in to RakkoDock**. |
| Sign in and download a small test file | The file opens correctly. The route shows **Direct connection** or **TURN relay**. |

A successful health check alone cannot verify WebSockets, the host device, or the route between peers.

### Connect the host and visitor

1. Open RakkoDock on the Windows PC or Android device that holds your files. Under **Shared locations**, add a test folder and select read-only access for the first connection.
2. Set a username and a unique password under **Access credentials**. Choose **Connection mode → WebRTC**.
3. Set **Backend URL** to the same address as `PUBLIC_ORIGIN`. Enter `HOST_API_TOKEN` as the **Host API key**. Leave **Share ID** blank for an automatic ID. Keep the generated **Share access key**.
4. Leave **STUN and TURN configuration** empty to inherit the backend settings. Keep **Require TURN relay** off for the first test.
5. Click **Start server**. When the host is ready, copy the entire **WebRTC share link** and send it privately to the visitor.
6. Open the original link in a current browser. For an internet test, keep the PC on Wi-Fi and use mobile data on the phone. Sign in using the file username and password from step 2.

| Screen | What to enter |
| --- | --- |
| Host app → **Host API key** | The private backend publishing token. Visitors never need this. |
| Browser → **Connect to RakkoDock** | The **Share ID** and **Share access key** from the host. Opening the full link fills these automatically. |
| Browser → **Sign in to RakkoDock** | The file username and password from **Access credentials**. |

The part of a share link after `#` carries the share ID and access key. The browser removes that part after reading it. Reopen the original private link if a refresh returns you to the connection screen. If a link leaks, stop sharing, generate a new access key and restart the share.

## Custom domain

You can use the HTTPS hostname provided by your host. To switch to a domain you own later, follow this order.

1. Add the hostname to your hosting service. Follow its domain verification and DNS instructions. On a VM, point the DNS record at the server and set the hostname in Caddy.
2. Wait for the TLS certificate to become valid and check `/health` over HTTPS. On Heroku use the **DNS Target** shown for the custom domain.
3. Set `PUBLIC_ORIGIN` to the new address and save the configuration. Set the same **Backend URL** in RakkoDock and restart sharing. Copy a fresh share link.

DNS routes requests to your service. `PUBLIC_ORIGIN` controls which public browser origin the backend accepts. An outdated value can let the page load while the connection fails.

[Azure custom domains](https://learn.microsoft.com/azure/app-service/app-service-web-tutorial-custom-domain) · [Heroku custom domains](https://devcenter.heroku.com/articles/custom-domains)

## TURN relay

If signaling works but the devices cannot establish a direct route, try a separate TURN service. A relay carries the encrypted transfer and may incur bandwidth charges. The Spring Boot app only issues connection details and temporary credentials.

For a [coturn](https://github.com/coturn/coturn) service configured for shared-secret authentication, set `TURN_URLS` to its actual endpoints and `TURN_SHARED_SECRET` to the matching private secret. For example, `turn:relay.example.org:3478?transport=udp,turns:relay.example.org:5349?transport=tcp` assumes both listeners exist with a valid certificate for the TLS endpoint.

Keep the secret on the backend and coturn server. A managed provider's API token may require a different integration. Test with **Require TURN relay** enabled, confirm the browser shows **TURN relay**, then switch it off to allow direct routes again.

## Troubleshooting

| Symptom | First check |
| --- | --- |
| `./mvnw` reports `Permission denied` | On Linux or macOS, run `chmod +x mvnw`. To preserve the permission in a fork, run `git update-index --chmod=+x mvnw` at its root and commit the mode change. |
| The app fails at startup | Inspect startup logs. Check Java 21, the token length, the exact origin and JSON syntax. |
| The page loads but shows **Offline** | Open the full current link. Confirm the host is running and the visitor has the correct share details. |
| `401 Invalid host API key` | The host app and backend must use the same publishing token. Check for extra spaces and quotes. |
| `403 Origin is not allowed` | Compare the browser's scheme, hostname and port with `PUBLIC_ORIGIN`. Check again after changing domains. |
| `409 Share ID is already online` | Stop the previous share or leave Share ID blank. A reservation expires after about 20 seconds if the host never registers. |
| The host is ready but the browser cannot reach signaling | Check WebSocket forwarding on `/signal`, HTTPS, a single running instance and any proxy authentication page. |
| **No working route** | Check the STUN value, retry on another network and consider TURN. |
| Connection works but file login fails | Check the hosting device's file credentials. File access permissions are set per shared location. |
| `429` or `503` | Check upgrade limits, the provider's quota, room capacity and startup logs. Visitors behind one proxy may share an address limit. |

## Configuration reference

| Variable | Default | Purpose |
| --- | --- | --- |
| `HOST_API_TOKEN` | Required | Publishing token of at least 24 characters. |
| `PUBLIC_ORIGIN` | Request scheme and host | Pin one exact public origin for production. Local app WebViews use loopback origins. |
| `PORT` | `8080` | Internal HTTP listener. Use the provider's assigned port where applicable. |
| `ICE_SERVERS_JSON` | `[]` | Up to 16 ICE server entries. A nonempty list in the host app replaces the default list. Reserve one entry for generated TURN credentials if enabled. |
| `TURN_URLS` | Empty | Comma-separated TURN URLs for temporary credentials. |
| `TURN_SHARED_SECRET` | Empty | Private coturn secret used with `TURN_URLS`. |
| `TURN_CREDENTIAL_TTL` | `7200` | Temporary credential lifetime in seconds, limited to 300–86400. |
| `MAX_ROOMS` | `100` | Total active and pending rooms for this process. |

<details>
<summary>Protocol and operating limits</summary>

- `GET /health` checks HTTP availability. `POST /api/rooms` accepts a Bearer host token and JSON containing `room`, `key`, `iceServers` and `relayOnly`. The response includes the room ID, host ticket and ICE servers.
- The host registers within 20 seconds. Both sides authenticate over `/signal` within 10 seconds of opening the WebSocket. Host and visitor exchange offers, answers and ICE candidates.
- Each room accepts up to four visitors. The backend allows 40 WebSocket upgrades per address per minute and 300 messages per socket per 10 seconds. It sends a ping every 20 seconds.
- The browser and host exchange file operations over an ordered `files-v1` WebRTC data channel. The visitor assets live in [src/main/resources/static](src/main/resources/static/). The local Web URL interface and native FTP service run separately in the device app.

</details>

See [LICENSE](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md) for distribution terms.
