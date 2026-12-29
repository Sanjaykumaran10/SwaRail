# Phase 4: Deployment and operations

This is a **single-host portfolio demo**, not a production railway system. No cloud resources are created by checking out this repository. The AWS deployment is deliberately manual and requires an account, a domain, cost approval and configuration.

## Deployment layout

```mermaid
flowchart LR
  U[Browser] -->|HTTPS :443| C[Caddy]
  C -->|private edge network| W[Angular / Nginx]
  W -->|/api| A[Spring Boot :8080]
  A --> P[(PostgreSQL)]
  A --> R[(Redis)]
  A --> K[Kafka]
  Worker[Background worker] --> K
  Worker --> P
  M[Prometheus] -->|private :9090| A
  M -->|private :9090| Worker
  G[Grafana] --> M
  Operator[Operator via SSM] -->|loopback port forward| G
```

Caddy exposes 80 (ACME/HTTPS redirect) and 443 only. Database, broker, cache, API, worker and frontend ports are not published in the deployment overlay. Prometheus and Grafana bind to loopback. Caddy blocks Actuator and Swagger routes at the public edge. The API and worker management servers use a separate private container port; database availability is required for readiness, but optional cache or broker outages do not make the core booking service unready.

Containers restart after a host reboot, with database/Kafka and monitoring volumes retained. Caddy persists certificate data. Docker log rotation limits application stack logs; Prometheus retains up to seven days or approximately 1 GB of data. These are learning defaults, not service-level guarantees.

## Try monitoring locally

Prerequisites: Docker Compose v2.24.4+ (for the deployment overlay's port reset), Docker Engine, and sufficient memory. From the repository root, set a local Grafana password without committing it:

```bash
export SWARAIL_GRAFANA_PASSWORD="$(openssl rand -hex 24)"
docker compose -f compose.yaml -f compose.monitoring.yaml up --build -d --wait
```

- Passenger interface: http://localhost:4200
- Grafana: http://localhost:3000 (user `admin`, password from your environment)
- Prometheus: http://localhost:9090
- Search and reserve/cancel a demo seat to generate metrics.

Open Grafana → Dashboards → SwaRail → SwaRail operations (10 panels). Scraping occurs every 10 seconds; rate panels need successive data points. The alert rules detect failed API scrapes, slow event publication, and HTTP 5xx rates. Inspect Prometheus → Alerts. No Alertmanager or external messaging service is configured; these are visible evaluation states, not paging.

Monitoring keeps the management port private. Without the monitoring overlay, native/local development continues using the original API Actuator endpoint. Avoid exposing Actuator or Grafana to public networks.

## AWS preparation (only after approval)

The template [infra/aws/swarail-demo.yaml](../infra/aws/swarail-demo.yaml) provisions a single EC2 instance in an **existing** public subnet and VPC. It includes a security group (only inbound TCP 80/443), an encrypted 30 GiB gp3 root volume, an SSM instance profile and IMDSv2. It deliberately does not enable SSH, create an EIP or start an AWS deployment automatically.

1. In the desired AWS region, choose the official Ubuntu Server 24.04 LTS x86-64 AMI with SSM Agent, and the existing VPC/public subnet with an internet gateway route. Review EC2, disk and public IPv4 prices in [AWS Pricing Calculator](https://calculator.aws/), set an AWS Budget alert, and review the CloudFormation change set **before** creating it. The template defaults to t3.medium; t3.large gives more room for image builds. Budget alerts are not hard spending caps. This stack should not be assumed free.
2. In CloudFormation, create the stack using the template and supply the four parameters. Acknowledge IAM resource creation only after reviewing the role. The template output contains the instance ID and public IPv4 address. Wait for the SSM-managed node to appear.
3. Connect via [Session Manager](https://docs.aws.amazon.com/systems-manager/latest/userguide/session-manager.html). Use the official [Docker Engine installation for Ubuntu](https://docs.docker.com/engine/install/ubuntu/) to install Docker and the Compose plugin plus git, curl, openssl and Python 3. Confirm `docker compose version` and use a supported modern release. Enable Docker on boot.
4. Point a DNS A record for your demo hostname at the instance public IPv4. Check that the name resolves before starting Caddy. The address can change after stop/start, so update DNS accordingly. Caddy automatically obtains/renews publicly trusted certificates where DNS, inbound ports and ACME validation are working. [Caddy HTTPS requirements](https://caddyserver.com/docs/automatic-https).
5. In an administrative SSM shell, clone the public repository to `/opt/swarail` as root, with no local source changes:

```bash
sudo -i
git clone https://github.com/Sanjaykumaran10/SwaRail.git /opt/swarail
cd /opt/swarail
install -d -m 700 /etc/swarail /var/backups/swarail
umask 077
{
  printf 'SWARAIL_SITE_ADDRESS=%s\n' 'rail.example.com'
  printf 'SWARAIL_DB_PASSWORD=%s\n' "$(openssl rand -hex 32)"
  printf 'SWARAIL_JWT_SECRET=%s\n' "$(openssl rand -base64 32)"
  printf 'SWARAIL_GRAFANA_PASSWORD=%s\n' "$(openssl rand -hex 24)"
} > /etc/swarail/swarail.env
chmod 600 /etc/swarail/swarail.env
```

Replace `rail.example.com` with a hostname you control when creating the file. Keep this file outside Git, and restrict access. Do not regenerate credentials over an existing installation: PostgreSQL and Grafana volumes retain their initialized passwords. Rotation is a separate operation.

For the first deployment, check out a **verified** main commit and deploy:

```bash
bash scripts/deploy.sh /etc/swarail/swarail.env /var/backups/swarail
```

The script checks secret-file permissions and values, backs up an existing running database, builds images serially, waits for healthy containers, and checks both internal readiness and the public HTTPS endpoint. It keeps the database and Kafka volumes. If the first deploy fails due to DNS, storage, memory or image issues, inspect logs and retry; do not delete volumes to troubleshoot.

## Optional CI/CD via GitHub Actions + AWS OIDC

CI executes Java unit and real Testcontainers integrations, Angular build, CloudFormation linting, and the real containerized deployment stack. A test-only HTTP Caddy entry point, ephemeral credentials and disposable volumes are used on the runner. CI also checks the private monitoring endpoints and performs a PostgreSQL backup/restore into a separate database.

The independent [manual deployment workflow](../.github/workflows/deploy-aws.yml) has no push or PR trigger. It checks that the exact **main** revision passed the push-triggered CI workflow. AWS authentication uses OIDC (short-lived credentials), not long-lived access keys. The owner must explicitly configure:

- GitHub environment `aws-demo`, with required reviewers and main-only deployment rules where available.
- Environment variables `AWS_REGION`, `AWS_INSTANCE_ID`, `AWS_DEPLOY_ROLE_ARN`.
- The GitHub OIDC identity provider in AWS IAM (`token.actions.githubusercontent.com`, audience `sts.amazonaws.com`). See [GitHub's AWS OIDC guide](https://docs.github.com/en/actions/how-tos/secure-your-work/security-harden-deployments/oidc-in-aws).
- A deployment role with trust conditions matching **only** `repo:Sanjaykumaran10/SwaRail:environment:aws-demo` and audience `sts.amazonaws.com`. Restrict `ssm:SendCommand` to the specific EC2 instance ARN and AWS-owned `AWS-RunShellScript` document, and permit `ssm:GetCommandInvocation` for status polling. This role executes root-level deployment commands on that instance, so never trust arbitrary repositories, branches or workflows. Keep this environment protected.

Example minimal permissions shape (replace REGION, ACCOUNT and INSTANCE_ID; not a template to blindly apply):

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": "ssm:SendCommand",
      "Resource": [
        "arn:aws:ec2:REGION:ACCOUNT:instance/INSTANCE_ID",
        "arn:aws:ssm:REGION::document/AWS-RunShellScript"
      ]
    },
    {
      "Effect": "Allow",
      "Action": "ssm:GetCommandInvocation",
      "Resource": "*"
    }
  ]
}
```

Trigger **Deploy verified main to AWS demo** manually only after the host is prepared. SSM fetches main, verifies the revision belongs to main history, checks out the exact tested SHA and runs the deployment script. A failed readiness or TLS check fails the workflow. No automatic retry, cloud provisioning, or cost commitment is hidden in CI. The workflow is not a tested real-cloud deployment until the owner configures and runs it.

## Operations, backups and recovery

To operate the deployed Compose project:

```bash
cd /opt/swarail
C=(docker compose -p swarail-deploy --env-file /etc/swarail/swarail.env -f compose.yaml -f compose.deploy.yaml -f compose.monitoring.yaml)
"${C[@]}" ps
"${C[@]}" logs --tail=100 api
"${C[@]}" exec -T api curl -fsS http://127.0.0.1:9090/actuator/health/readiness
bash scripts/backup.sh /etc/swarail/swarail.env /var/backups/swarail/manual-$(date -u +%Y%m%dT%H%M%SZ).dump
```

The backup is a private PostgreSQL custom-format archive; pg_restore validates the archive index. CI restores an archive to an isolated database. Backups contain account and booking data; encrypt and copy them off-host before terminating/replacing the instance. Keep a bounded retention policy and periodically test restoring. Backups on the same EC2 root disk do **not** protect against disk loss or instance termination. Kafka and Grafana state need their own backup/retention policy if required.

If an app-only revision has no incompatible schema changes, deploy an earlier verified revision after taking a backup. Never assume reverting source code undoes a Flyway migration. For incompatible schema changes, use a tested forward fix or a planned restore into a fresh database and switch only after verification; this can require downtime and may lose changes since the backup.

Use SSM port forwarding from an authorized workstation to access Grafana without opening port 3000:

```bash
aws ssm start-session --target INSTANCE_ID --document-name AWS-StartPortForwardingSession --parameters '{"portNumber":["3000"],"localPortNumber":["3000"]}'
```

Open http://localhost:3000. This needs the AWS CLI, Session Manager plugin and authorization. Do not add inbound Grafana, Postgres, Redis or Kafka port rules.

## Cost and operational boundaries

Stop or delete unused resources when the demo is no longer needed; stopping EC2 does not eliminate all costs, and deleting the stack deletes its root volume. Review AWS billing and backup separately before deletion. This setup lacks multi-AZ database replication, multiple application replicas, managed Kafka, off-host backup automation, WAF/rate limiting, external alert routing, rolling deployments and production authentication lifecycle. Use fictional accounts and demo inventory. These are explicit trade-offs before Phase 5, not production claims.
