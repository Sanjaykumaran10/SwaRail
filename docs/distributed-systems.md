# Phase 5 — Scaling without breaking booking consistency

The system now has two independently deployable runtime roles built from the same Spring Boot artifact. This is an incremental **modular-monolith-to-distributed-runtime** design, not a claim of fully independent, database-per-service microservices.

```mermaid
flowchart LR
  U[Passengers] --> GW[Angular and Nginx gateway]
  GW --> A1[Stateless API replica 1]
  GW --> A2[Stateless API replica 2]
  A1 --> DB[(PostgreSQL)]
  A2 --> DB
  A1 --> R[(Redis cache)]
  A2 --> R
  DB --> OUT[Transactional outbox]
  OUT --> W1[Worker replica 1]
  OUT --> W2[Worker replica 2]
  W1 --> K[Kafka]
  W2 --> K
  K --> W1
  K --> W2
  W1 --> DB
  W2 --> DB
```

## Why this boundary?

The synchronous booking path needs one source of truth for account/service locking, idempotency and unique seat-leg rows. Splitting seat allocation into independent databases would require a distributed consistency protocol and introduce new failure modes. Instead:

- API replicas accept stateless JWTs signed with the same stable key, query Redis for **static route data** and commit bookings/outbox rows atomically in PostgreSQL. The API has no publisher or consumer enabled and can start without Kafka.
- The worker enables the publisher and Kafka listener but disables passenger REST controllers and Swagger. Workers claim outbox rows with database leases; Kafka consumer-group coordination and notification event IDs make repeated delivery harmless. A stopped worker delays notifications rather than booking commits. Recovery is eventual, not guaranteed instant.
- Nginx uses dynamic DNS discovery in Compose, round-robin upstreams and bounded failover for connection failures. It does not enable retry of already-sent non-idempotent POSTs. Requests may still fail transiently; retain the existing client idempotency key when retrying bookings. In Kubernetes the upstream is a ClusterIP Service; Kubernetes routes to ready API pods.
- Prometheus discovers API and worker replicas separately via DNS in Compose. Pending-outbox metrics query the **shared** database, so Grafana uses the maximum across replicas rather than summing duplicate gauges. Worker failure and outbox age are distinct alerts.

## Local scaling lab (Docker Compose)

Uses the existing Docker images/Compose workflow. A single API still works with the original local port 8080. For multiple replicas, remove that host port so all calls go through Nginx, and configure one JWT key. Use a separate disposable project so tests cannot alter your regular data.

```bash
export SWARAIL_JWT_SECRET="$(openssl rand -base64 32)"
C=(docker compose -p swarail-scale -f compose.yaml -f compose.scale.yaml)
"${C[@]}" up --build -d --wait --scale api=1
export SWARAIL_API_BASE=http://127.0.0.1:4200
python3 scripts/distributed_smoke.py traffic --replicas 1 --label single
"${C[@]}" up -d --wait --no-deps --scale api=2 api
python3 scripts/distributed_smoke.py traffic --replicas 2 --label scaled
```

The lab-only response header identifies the serving container, disabled in normal deployments. The benchmark warms the route, checks identical results, reports actual distribution, p50/p95 and throughput from 200 requests with 12 workers. Do not infer production capacity or a guaranteed performance improvement: both replicas share CPU, PostgreSQL and Redis.

Try a **worker outage** in the disposable lab:

```bash
"${C[@]}" stop worker
python3 scripts/distributed_smoke.py outage --state /tmp/swarail-outage.json
"${C[@]}" up -d --wait --no-deps --scale worker=2 worker
python3 scripts/distributed_smoke.py recover --state /tmp/swarail-outage.json
"${C[@]}" exec -T db psql -v ON_ERROR_STOP=1 -U swarail -d swarail < scripts/distributed_fixture.sql
python3 scripts/distributed_smoke.py race
```

This last fixture mutates a disposable database: 20 overlapping one-seat requests across two API replicas compete for four seats, with expected four confirmed and sixteen waiting. Do not insert it into an existing or live database. The test also verifies all notification records.

When finished, `"${C[@]}" down -v` removes **only this named lab's** containers and volumes. Do not use the same project name as your regular deployment. Stop the existing local stack first to avoid port collisions.

## Kubernetes and Terraform (no AWS provisioning)

Requirements: Docker, kind, kubectl, Terraform 1.6+ and a machine with enough memory/disk to run the lab. CI uses a **disposable local kind cluster** and a restricted Terraform configuration; no AWS provider, credentials, load balancer or EKS cluster is involved. Kubernetes is not required for the Phase 4 EC2/Compose deployment.

1. Create a dedicated cluster and verify its context. Do not reuse an existing cluster or change the Terraform provider to a production context.

```bash
kind create cluster --name swarail
kubectl config current-context  # must be kind-swarail
terraform -chdir=infra/terraform/lab init
terraform -chdir=infra/terraform/lab validate
terraform -chdir=infra/terraform/lab plan -out=lab.tfplan
terraform -chdir=infra/terraform/lab apply lab.tfplan
```

Terraform manages **only** the lab namespace and object-count quota; the workload manifests remain a separate declarative deployment. Inspect the plan before applying. Terraform state is local and ignored by Git. Kubernetes runtime credentials are generated separately, never in Terraform state or source control.

2. Build and load images, create ephemeral credentials, and start data services.

```bash
docker build -t swarail-backend:lab backend
docker build -t swarail-web:lab frontend
kind load docker-image --name swarail swarail-backend:lab swarail-web:lab
K=(kubectl --context kind-swarail -n swarail-lab)
"${K[@]}" create secret generic swarail-secrets \
  --from-literal=database-password="$(openssl rand -hex 32)" \
  --from-literal=jwt-secret="$(openssl rand -base64 32)"
"${K[@]}" apply -f infra/k8s/data.yaml
"${K[@]}" rollout status statefulset/db --timeout=240s
"${K[@]}" rollout status statefulset/kafka --timeout=240s
"${K[@]}" rollout status deployment/redis --timeout=180s
"${K[@]}" apply -f infra/k8s/app.yaml
for name in api worker web; do "${K[@]}" rollout status "deployment/$name" --timeout=300s; done
"${K[@]}" port-forward --address=127.0.0.1 svc/web 4200:80
```

Visit http://localhost:4200. In another terminal, run the traffic benchmark against the same URL. All Services are ClusterIP/headless: no node ports or public service exposure. Application pods disable Kubernetes service-link environment injection and explicitly set numeric Redis port 6379: the default injected `REDIS_PORT=tcp://<service-ip>:6379` would otherwise collide with Spring Boot configuration and prevent startup. The two stateful single-replica services use persistent volume claims. Kubernetes Secrets in the lab are not a production secret-management solution; restrict access to the cluster.

3. Practice scaling and recovery:

```bash
K=(kubectl --context kind-swarail -n swarail-lab)
"${K[@]}" get pods,pvc,svc
"${K[@]}" scale deployment/worker --replicas=2
"${K[@]}" rollout status deployment/worker --timeout=240s
"${K[@]}" get pods -l app=api
# Delete ONE disposable API pod by its actual name; Kubernetes replaces it.
"${K[@]}" delete pod API_POD_NAME
"${K[@]}" rollout status deployment/api --timeout=240s
SWARAIL_API_BASE=http://127.0.0.1:4200 python3 scripts/distributed_smoke.py traffic --replicas 2 --label replacement
```

The CI Kubernetes job additionally exercises worker scale-to-zero and recovery, concurrent booking on two replicas, and API pod loss/replacement. Probes gate routing and restart unhealthy application pods. No Kubernetes Metrics Server is installed, so scaling is **manual**, not HPA autoscaling. The Phase 4 Prometheus/Grafana stack remains available in Compose; the kind manifests do not deploy monitoring.

4. Clean up the **disposable** lab. Destroying the namespace removes all resources and PVCs in it. Do not do this on a cluster with data you need.

```bash
terraform -chdir=infra/terraform/lab destroy
kind delete cluster --name swarail
```

## Boundaries and next engineering steps

- This is a learning lab, not multi-AZ high availability. PostgreSQL and Kafka each have one replica; Redis is ephemeral and the workers share the database schema. A single-node failure is outside the lab's availability guarantees.
- CI runner load measurements are controlled comparisons, not claims of 1,000+ concurrent users or SLA. HPA, cluster autoscaling, leader election, replicated databases, managed brokers, network-policy enforcement, production gateway authentication/rate limiting and cloud costs require separate decisions.
- Do not run two separate deployment stacks against the same database or Kafka consumer group unless intentionally coordinating their lifecycles.
- A sensible next architecture experiment is to measure DB lock wait and outbox delivery lag under higher contention, then decide whether extracting a dedicated notification store/API or partitioning inventory actually pays off.
