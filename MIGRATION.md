# Replace the RakkoDock Node.js backend

The browser UI, environment variable names and app protocol stay the same. This migration requires a Java runtime. No Android or Windows build is needed.

## Repository

1. Save the current commit for rollback. If your branch deploys automatically, prepare the change on a separate branch or pause automatic deployment while switching runtimes.
2. Remove the old backend's `server.mjs`, `package.json`, `package-lock.json`, `public/` and `test/`. The new UI lives under `src/main/resources/static/`. Keep your Git history, private configuration and unrelated files.
3. Extract the full archive at the repository root. Replace the old Dockerfile, Procfile, app.json, README and dotfiles with the included versions. Keep `.mvn/` and `.env.example`. Never commit a populated .env file.
4. Confirm that pom.xml, system.properties and Procfile are at the root. Run `./mvnw clean verify` or `.\mvnw.cmd clean verify` on Windows. Preserve the executable bit on mvnw when committing from Windows with `git update-index --chmod=+x mvnw` after staging.
5. Commit the removals and additions together. Run one instance of the new backend and verify it before switching regular traffic.

## Existing Heroku app

1. Check that the existing domain and TLS certificate are active. Keep the existing HOST_API_TOKEN, PUBLIC_ORIGIN, ICE_SERVERS_JSON and any TURN configuration. The app's Backend URL and PUBLIC_ORIGIN should match exactly. Heroku assigns PORT.
2. Under the app's Settings, replace a pinned Node.js buildpack with the official Java buildpack. If the app uses the classic buildpack CLI and Node.js is the only buildpack, the command is `heroku buildpacks:set heroku/java --app YOUR_APP_NAME`. Other platforms can run the executable JAR or use Docker.
3. Deploy the Java commit. The Procfile runs `java -jar target/rakkodock-backend.jar`. Keep a single web process. Check the logs for successful startup and check that HTTPS GET /health returns `{"ok":true}`.
4. Restart sharing in RakkoDock. Open the fresh share link in a browser, sign in, open a folder, and transfer a small test file. Check direct connectivity from a second network if applicable. Restore automatic deployment if you paused it.

Deployment restarts signaling and ends active sessions. Plan the switch between transfers. If rollback is necessary, restore the previous release and its Node.js buildpack for subsequent builds. Restart the host share after rollback.
