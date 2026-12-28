# HIMS backend deployment

HIMS uses Java 17, Maven Wrapper 3.9.12, Spring Boot 3.2.5, and embedded Tomcat in an executable `hims.war`. The default application endpoint is port 8080 at the root context. Compose runs one backend on an outbound-capable bridge network. PostgreSQL stays on its external server and the frontend stays on Netlify.

## Build and deploy

Install Docker Engine with BuildKit and the Compose plugin on the Linux host. Start with **2 vCPUs and 1.5 GiB for the container**, and allow at least **2 GiB RAM for the VM**. Build in CI or on a separate builder if the VM also serves live traffic.

```sh
umask 077
cp -n .env.example .env
chmod 600 .env
# Review the deployment configuration in .env.
sudo install -d -m 0750 -o 10001 -g 10001 ../data ../data/images ../data/private ../data/logs
docker compose config --quiet
docker compose build backend
docker compose up -d --wait --wait-timeout 240 backend
```

For a registry image, set `HIMS_IMAGE` to the published tag, run `docker compose pull backend`, and add `--no-build` to the up command. Compose loads the `docker` profile after the selected application profile, which defaults to the project's original `uat` profile. The database schema must already exist. The Docker profile disables Hibernate schema updates and SQL/bind logging. Normal application requests and existing scheduled jobs can write data, so use a dedicated staging database during validation.

The image uses Temurin 17 on Ubuntu 24.04 with glibc. The build runs the pinned Maven wrapper on the builder architecture and shares a BuildKit Maven download cache across source changes. The runtime contains the executable WAR, Java 17 JRE, curl for health checks, and font packages for AWT/JasperReports. DejaVu covers existing templates and Liberation fonts provide a metric-compatible fallback for Arial. Validate PDF layout, embedding, and glyph coverage on the target. The WAR stays intact to preserve its embedded Tomcat launcher and classpath resources. Boot's layering would mainly improve image pushes when only application classes change. AppCDS was deferred pending a representative startup baseline.

Builds run the test suite with the database-backed `HimsApplicationTests` context test explicitly excluded. Run that test separately with `./mvnw -Dtest=HimsApplicationTests test` and an approved staging environment. A unit-test failure fails the image build. `MAVEN_SKIP_TESTS=true` is an explicit opt-out.

## Environment and integrations

- Set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD` with the external database credentials. Use a least-privilege application role and a private DNS name or IP reachable from the VM via OCI routing, network security groups, and the database firewall. There is no PostgreSQL port mapping.
- For TLS, use `sslmode=verify-full` and a DNS name that matches the database certificate. Mount the issuing CA read-only via a deployment-local Compose override and add `&sslrootcert=/run/db-ca/ca.crt` to the JDBC URL as appropriate for your PostgreSQL certificate chain. Make the mounted CA readable by UID 10001. Keep override files and certificates outside the build context.
- Use a Base64-encoded JWT signing secret with at least 64 random bytes for HS512. Keep the existing signing secret if active tokens must survive a migration. `ABDM_TOKEN_KEY` is required at startup and must decode from Base64 to exactly 32 bytes. Preserve this key when moving an existing database because previously stored ABDM tokens depend on it.
- Set the Razorpay key ID and secret for the existing client bean and configure the webhook secret when using webhooks. Configure ABDM endpoints and callback registration, PACS viewers, dcm4chee HL7/DICOMweb, SMS and WhatsApp credentials as applicable. Review scheduled ABDM activity and outbound endpoints before the first start. Supply any site-specific application-property overrides via Spring environment settings.
  - Set `HIMS_ALLOWED_ORIGINS` to exact browser origins for APIs and SockJS. An empty list allows same-origin access only. UAT development also accepts `HIMS_ALLOWED_ORIGINS='*'` for APIs with browser credentials disabled. Send JWTs in the Authorization header and omit cross-origin cookies. In this mode, set `HIMS_SOCKET_ORIGINS` to exact origins for credentialed SockJS connections. Restore the explicit API list before switching to production.
- This checkout's ignored `.env` contains the settings recovered from the original active UAT configuration. The versioned `.env.example` lists the supported variables with placeholders for credentials and private endpoints. Protect `.env` and restrict Docker socket access. Docker administrators can inspect runtime environment values. Rotate previously committed deployment credentials and JWT signing material in coordination with integrations and sessions. Git history can still contain the original values.

## Storage and reverse proxy

Compose bind-mounts `../data` by default, so `data` sits beside `hims_java`. Change the host path with `HIMS_DATA_DIR`. On Linux, prepare the directory and its subdirectories for UID/GID 10001 before starting Compose. On Docker Desktop, make the host path available to the Linux engine and create the same three subdirectories.

The application serves images in `../data/images/` through the existing `/uploads/**` mapping. PAC scan copies and consent documents go under `../data/private/`. Application logs rotate under `../data/logs/`, with a 100 MB cap on archived logs. Docker's stdout/stderr rotation still applies. If you change container paths, keep them under `/var/lib/hims` and keep private documents outside the served image directory. Copy existing uploads and reconcile database records that store absolute Windows paths or legacy URL prefixes before cutover. Include the data directory in protected backups and restore testing. Review the existing public upload, image, and bootstrap routes before internet exposure.

Run Nginx on the host with a valid HTTPS certificate and configure its upstream for the Compose loopback port. Use the following inside the TLS server block. Declare the `map` in the Nginx `http` block. Publish only HTTPS and any HTTP redirect on the OCI firewall. Keep the backend loopback-only so the proxy controls forwarded headers.

```nginx
# http block
map $http_upgrade $hims_connection {
    default upgrade;
    ''      close;
}

# HTTPS server block
client_max_body_size 10m;
location = /actuator { return 404; }
location ^~ /actuator/ { return 404; }

location / {
    proxy_pass http://127.0.0.1:8080;
    proxy_http_version 1.1;
    proxy_set_header Host $host;
    proxy_set_header Forwarded "";
    proxy_set_header X-Forwarded-Host $host;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Forwarded-Port $server_port;
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_set_header X-Forwarded-Prefix "";
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection $hims_connection;
}
```

The backend drops Linux capabilities, runs without root, blocks privilege escalation, and rotates stdout/stderr logs. The readiness check uses the main Tomcat port and requires both application readiness and PostgreSQL health. Actuator exposes only health with component names and details suppressed. Nginx blocks it externally. Compose marks readiness failures as unhealthy while the restart policy handles process exits.

## Resource tuning and validation

Set the CPU limit as a YAML number under `services.backend.deploy.resources.limits.cpus` in `compose.yaml` or a deployment-local Compose override. For example, `cpus: 1.5` caps the service at one and a half CPUs.

Java 17 sizes the heap from the container limit. The 50% cap leaves about 768 MiB at the default limit for metaspace, stacks, direct buffers, native libraries, and other memory. Serial GC limits GC threads on small hosts. Test G1 by replacing `-XX:+UseSerialGC` with `-XX:+UseG1GC` if concurrent workloads show excessive GC pauses. Keep the headless option for report generation. Tune the default Hikari pool of two idle and eight maximum connections against database capacity and measured connection wait. Tomcat starts with five spare threads and caps its worker pool at 50. Load-test PDF generation, uploads, and imaging before reducing the memory limit.

On an approved staging database, run the checks below from the deployment directory after building. The elapsed value is the deployment-to-healthy time, including Compose and probe scheduling.

```sh
time docker compose up -d --wait --wait-timeout 240 backend
cid=$(docker compose ps -q backend)
image_id=$(docker inspect --format '{{.Image}}' "$cid")
docker image inspect --format '{{.Os}}/{{.Architecture}} size={{.Size}} user={{.Config.User}}' "$image_id"
docker inspect --format 'memory={{.HostConfig.Memory}} nanoCPUs={{.HostConfig.NanoCpus}} health={{.State.Health.Status}}' "$cid"
docker compose exec -T backend id
docker compose exec -T backend sh -c 'curl -fsS "http://127.0.0.1:$SERVER_PORT/actuator/health/readiness"'
docker stats --no-stream "$cid"
time docker compose stop backend
docker compose logs --tail 35 backend
docker inspect --format 'exit={{.State.ExitCode}} oom={{.State.OOMKilled}}' "$cid"
```

Check the application log for Spring's startup duration and graceful shutdown completion. Exercise a representative in-flight staging request while stopping to verify it completes. Capture idle memory after warmup and before load. Inspect or scan image contents and history for unintended credentials, then test HTTPS preflights from allowed and denied browser origins. Verify fresh uploads, private document downloads, and reports. Review the pinned application dependencies and base layers with your release vulnerability scanner.

The Temurin base tags cover Linux AMD64 and ARM64. Use native staging on both architectures when releasing a multi-platform image. With a Buildx builder capable of both platforms, publish and inspect the manifest with the following commands. [Eclipse Temurin official image manifest](https://github.com/docker-library/official-images/blob/master/library/eclipse-temurin)

```sh
docker buildx build --platform linux/amd64,linux/arm64 \
  -t registry.example.com/hims/backend:release --push .
docker buildx imagetools inspect registry.example.com/hims/backend:release
```
