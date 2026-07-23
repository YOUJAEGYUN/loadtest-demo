# loadtest-demo

Spring Boot 데모 앱이 의도적으로 CPU 부하를 발생시켜 Kubernetes HPA의 자동 확장/축소와 Datadog 로그 기반 모니터링 동작을 검증합니다.

이 문서는 처음 프로젝트를 접한 사람이 다음 순서를 그대로 따라 할 수 있게 정리되어 있습니다.

1. 로컬에서 실행
2. API 동작 확인
3. `linux/amd64` Docker 이미지 빌드 및 Amazon ECR Push
4. Amazon EKS 배포 및 HPA 확인
5. Datadog 로그 수집 및 Monitor·Dashboard 구성
6. 두 시나리오로 알림 동작 검증

> [!WARNING]
> `/cpu`는 인증 없이 큰 CPU 연산을 실행합니다. 현재 `service.yaml`은 인터넷 공개 LoadBalancer이므로 학습·검증 환경에서만 사용하세요. 운영 환경에서는 인증, 접근 IP 제한, Rate Limit, 비용 제한이 필수입니다. 실제 클러스터에서는 비용 관리 차원에서 Service를 삭제한 상태이며, 필요할 때 관리자가 `kubectl apply -f kubernetes/service.yaml`로 복구합니다.

## 목차

- [구성 및 동작 원리](#구성-및-동작-원리)
- [기술 스택](#기술-스택)
- [프로젝트 구조](#프로젝트-구조)
- [사전 준비](#사전-준비)
- [로컬 실행](#로컬-실행)
- [API 사용법](#api-사용법)
- [애플리케이션 로그](#애플리케이션-로그)
- [두 시나리오 실행 스크립트](#두-시나리오-실행-스크립트)
- [Docker 이미지 빌드](#docker-이미지-빌드)
- [Amazon ECR Push](#amazon-ecr-push)
- [Amazon EKS 배포](#amazon-eks-배포)
- [HPA 확인](#hpa-확인)
- [Datadog 로그 수집](#datadog-로그-수집)
- [Datadog Monitor·Dashboard 구성](#datadog-monitor·dashboard-구성)
- [환경변수](#환경변수)
- [문제 해결](#문제-해결)
- [보안 및 비용 주의사항](#보안-및-비용-주의사항)

## 구성 및 동작 원리

```mermaid
flowchart LR
    U[사용자 또는 run-cpu-test.sh] --> NLB[AWS LoadBalancer]
    NLB --> SVC[Kubernetes Service]
    SVC --> POD[loadtest-demo Pod]
    POD -->|CPU 사용량 증가| HPA[Kubernetes HPA]
    HPA -->|replicas 1~5 조정| POD
    POD -->|stdout/stderr| DD[Datadog Agent]
    DD --> LOGS[Datadog Logs]
    LOGS --> LM[Log-based Metric x4]
    LM --> CPU_IN[sol-CPU 부하 요청 감지]
    LM --> ACTIVE[sol-승인된 시험 진행 신호 감지]
    CPU_IN --> COMPOSITE[sol-승인되지 않은 CPU 부하 Composite Monitor]
    ACTIVE --> COMPOSITE
    COMPOSITE -->|email| MAIL[dbworbs10@naver.com]
```

핵심 진리표:

| 상황 | CPU input | 진행 신호 input | Composite | 이메일 |
|---|---|---|---|---|
| 평시 (요청 없음) | OK | OK | OK | 없음 |
| `/cpu`만 호출 → 파드 증가 | Alert | OK | **Alert** | **발송** |
| `/load/test` 후 `/cpu` → 파드 증가 | Alert | Alert | OK | 억제 |
| `/load/end` 후 약 2분 경과, CPU 요청 잔존 | Alert | OK | Alert | 발송 |

## 기술 스택

| 구분 | 기술/버전 | 설명 |
|---|---|---|
| 애플리케이션 | Spring Boot 4.1.0 | REST API 및 Actuator |
| 언어 | Java 21 (컴파일 대상) | `pom.xml` 참고 |
| Maven | Maven Wrapper 3.9.16 | `./mvnw` 로 사용 |
| 컨테이너 런타임 | Eclipse Temurin JDK 23 | Docker 이미지 Java 런타임 |
| 부하 실행기 | Bash + `curl` | `loadtest/run-cpu-test.sh` |
| 컨테이너 빌드 | Docker Buildx | `linux/amd64` 강제 |
| 오케스트레이션 | Amazon EKS | Deployment, Service, HPA |
| 이미지 저장소 | Amazon ECR | 이미지 저장 |
| 모니터링 | Datadog US1 (DPN | GS Neotek | MSY) | 로그 수집 + Log/Composite Monitor + Dashboard |

## 프로젝트 구조

```text
loadtest-demo/
├── Dockerfile
├── pom.xml
├── mvnw / mvnw.cmd
├── src/main/java/com/example/loadtest_demo/
│   ├── LoadtestDemoApplication.java
│   ├── controller/LoadController.java
│   └── monitoring/
│       ├── DomainEvent.java, DomainEventCodec.java, DomainEventLogger.java
│       ├── MonitoringProperties.java, RuntimeIdentity.java
│       └── PodLifecycleLogger.java
├── src/main/resources/application.yaml
├── loadtest/run-cpu-test.sh
├── kubernetes/
│   ├── deployment.yaml, service.yaml, hpa.yaml
└── datadog/
    ├── README.md, apply-us1.sh, create-log-metrics.sh
    ├── log-metrics.json, monitor-definitions.json, dashboard.json
```

패키지는 반드시 `com.example.loadtest_demo` 하위여야 합니다. 그렇지 않으면 Spring 컴포넌트 스캔에 잡히지 않습니다.

## 사전 준비

로컬 실행: Git, JDK 21, `curl`.

EKS·Datadog까지 진행하려면 추가로 Docker Desktop(Buildx), AWS CLI v2, `kubectl`, Helm 3.

macOS + Homebrew 예:

```bash
brew install openjdk@21 awscli kubectl helm
brew install --cask docker
```

AWS 자격 증명과 kubeconfig 확인:

```bash
aws sts get-caller-identity
aws eks update-kubeconfig --region ap-northeast-2 --name <YOUR_EKS_CLUSTER_NAME>
kubectl cluster-info
```

Datadog API/App Key는 Git, README, YAML, 셸 스크립트에 평문으로 넣지 마세요. 반드시 셸 환경변수 또는 Kubernetes Secret으로 관리합니다.

## 로컬 실행

```bash
git clone <YOUR_GITHUB_REPOSITORY_URL>
cd loadtest-demo
chmod +x mvnw loadtest/run-cpu-test.sh

./mvnw clean test
./mvnw clean package        # target/loadtest-demo-0.0.1-SNAPSHOT.jar
./mvnw spring-boot:run      # 8080 포트

curl http://localhost:8080/hello
```

## API 사용법

서버는 시험 상태를 **저장하지 않습니다.** START/END는 감사 이벤트이고, 현재 활성 상태는 Datadog이 최근 2분간 `loadtest.lifecycle.start` 또는 `loadtest.lifecycle.heartbeat` Count가 1 이상인지로 판단합니다.

| Method | Path | 파라미터 | 설명 |
|---|---|---|---|
| GET | `/hello` | 없음 | 헬스 체크 |
| GET | `/load/test` | `testId`, `testType` | 시험 시작 감사 이벤트 |
| GET | `/load/heartbeat` | `testId`, `testType` | 2분 이상 시험용 활성 신호 |
| GET | `/load/end` | `testId`, `testType` | 시험 종료 감사 이벤트 |
| GET | `/cpu` | `testId`, `testType` | CPU 집약 연산 + 요청/결과 이벤트 |

파라미터 규칙:

- `testId`: `[A-Za-z0-9._-]{1,64}`. 기본값 `manual`.
- `testType`: `application.yaml`의 `monitoring.allowed-test-types`에 포함되어야 함. 기본값 `demo`. 허용: `demo`, `basic`, `associate`, `junior`, `future`, `professional`, `sample`.

수동 호출 예:

```bash
export BASE_URL=http://localhost:8080
export TEST_ID=manual-$(date +%s)
export TEST_TYPE=demo

curl "$BASE_URL/load/test?testId=$TEST_ID&testType=$TEST_TYPE"
curl "$BASE_URL/cpu?testId=$TEST_ID&testType=$TEST_TYPE"
curl "$BASE_URL/load/heartbeat?testId=$TEST_ID&testType=$TEST_TYPE"
curl "$BASE_URL/load/end?testId=$TEST_ID&testType=$TEST_TYPE"
```

> [!CAUTION]
> `/cpu` 한 번은 5억 회 정수 덧셈을 수행합니다. 응답이 오래 걸리고 CPU 사용량이 크게 증가하는 것이 정상이며, EKS에서는 HPA가 파드를 스케일아웃하도록 유도합니다.

## 애플리케이션 로그

컨트롤러는 두 종류 로그를 남깁니다.

1. **구조화 JSON Domain Event**(Datadog Log-based Metric의 원본)
2. **한글 요약 로그**(사람이 stdout에서 즉시 읽기 위한 용도)

JSON 예:

```json
{"schema_version":"1.0","event_type":"cpu_load","event_phase":"requested",
 "timestamp":"2026-07-22T04:00:00Z","test_id":"unauthorized-1735...",
 "test_type":"demo","cluster":"test-eks","namespace":"default",
 "deployment":"loadtest-demo","pod_name":"loadtest-demo-...","kube_node":"ip-...",
 "host":"ip-...","event_status":"accepted","message":"CPU 부하 요청을 시작했습니다."}
```

`application.yaml`의 로깅 정책:

```yaml
logging:
  pattern:
    console: "%msg%n"
  level:
    root: WARN
    com.example.loadtest_demo: INFO
```

`root: WARN`으로 Tomcat/Spring INFO 노이즈를 줄이고, 도메인 이벤트만 뚜렷하게 남깁니다.

## 두 시나리오 실행 스크립트

k6는 사용하지 않습니다. `/cpu`를 두 번 병렬로 호출하면 데모의 HPA 목표(CPU 10%)를 넘어 파드가 늘어납니다.

### 시나리오 A — 승인되지 않은 CPU 부하 (알림 발생 예상)

```bash
BASE_URL=http://<LB_HOST> ./loadtest/run-cpu-test.sh unauthorized
```

`/cpu`만 2회 병렬 호출 → 파드 스케일아웃 → 시험 진행 신호 없음 → Composite Monitor Alert → **`dbworbs10@naver.com`로 이메일 발송 예상.**

### 시나리오 B — 승인된 시험 (알림 억제 예상)

```bash
BASE_URL=http://<LB_HOST> ./loadtest/run-cpu-test.sh authorized
```

순서: `/load/test` → `/cpu` 2회 병렬 → `/load/heartbeat` → `/load/end`. 시험 진행 신호가 있으므로 파드가 늘어도 Composite Monitor는 Alert로 전환되지 않아 **이메일 미발송 예상.**

`TEST_ID`, `TEST_TYPE`을 지정할 수도 있습니다:

```bash
BASE_URL=http://<LB_HOST> TEST_ID=my-run-001 TEST_TYPE=basic \
  ./loadtest/run-cpu-test.sh authorized
```

## Docker 이미지 빌드

Dockerfile은 미리 빌드된 JAR를 복사합니다. 먼저 Maven으로 JAR를 만든 뒤 `linux/amd64`로 강제 빌드하세요.

```bash
./mvnw clean package
export IMAGE_TAG=v3.2

docker buildx build --platform linux/amd64 \
  -t "loadtest-demo:$IMAGE_TAG" --load .

docker image inspect "loadtest-demo:$IMAGE_TAG" \
  --format '{{.Os}}/{{.Architecture}}'
# → linux/amd64 이어야 함
```

Apple Silicon Mac에서 `--platform linux/amd64`를 빼먹으면 `arm64` 이미지가 EKS(`amd64` 노드)에서 `no match for platform in manifest`로 실패합니다.

## Amazon ECR Push

```bash
export AWS_ACCOUNT_ID=<YOUR_AWS_ACCOUNT_ID>
export AWS_REGION=ap-northeast-2
export ECR_REPOSITORY=loadtest-demo
export IMAGE_TAG=v3.2
export ECR_REGISTRY="$AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com"
export ECR_IMAGE="$ECR_REGISTRY/$ECR_REPOSITORY:$IMAGE_TAG"

aws ecr describe-repositories --repository-names "$ECR_REPOSITORY" \
  --region "$AWS_REGION" >/dev/null 2>&1 \
  || aws ecr create-repository --repository-name "$ECR_REPOSITORY" \
      --region "$AWS_REGION"

aws ecr get-login-password --region "$AWS_REGION" \
  | docker login --username AWS --password-stdin "$ECR_REGISTRY"

docker tag "loadtest-demo:$IMAGE_TAG" "$ECR_IMAGE"
docker push "$ECR_IMAGE"

aws ecr describe-images --repository-name "$ECR_REPOSITORY" \
  --image-ids imageTag="$IMAGE_TAG" --region "$AWS_REGION"
```

한 번에 빌드+Push:

```bash
docker buildx build --platform linux/amd64 -t "$ECR_IMAGE" --push .
```

## Amazon EKS 배포

1. `kubernetes/deployment.yaml`의 `image:`를 방금 Push한 `$ECR_IMAGE`로 갱신합니다.
2. 리소스 정책 요약:

   | 항목 | 값 |
   |---|---:|
   | 초기 파드 | 1 |
   | CPU request / limit | 200m / 500m |
   | Memory request / limit | 256Mi / 512Mi |
   | HPA min / max | 1 / 5 |
   | HPA 목표 CPU | 10% (관찰 편의를 위한 데모 값) |

3. 적용:

   ```bash
   kubectl apply -f kubernetes/deployment.yaml
   kubectl apply -f kubernetes/hpa.yaml
   # service.yaml은 사용자 승인 후에만 재적용 (비용 관리)
   
   kubectl rollout status deployment/loadtest-demo --timeout=5m
   kubectl get deploy,pods,hpa
   kubectl logs -l app=loadtest-demo --tail=100 --prefix
   ```

4. Service가 실행 중이면 LoadBalancer hostname 확인:

   ```bash
   kubectl get service loadtest-demo -w
   export LB_HOST=$(kubectl get service loadtest-demo \
     -o jsonpath='{.status.loadBalancer.ingress[0].hostname}')
   curl "http://$LB_HOST/hello"
   ```

   Service는 `HTTP :80 → 컨테이너 :8080`으로 매핑됩니다. TLS 없음, `https://`로 접근하면 Tomcat이 `Invalid character found in method name [0x16 0x03 0x01 ...]` 오류를 남깁니다.

## HPA 확인

```bash
kubectl top nodes
kubectl top pods
kubectl get hpa loadtest-demo-hpa -w
```

다른 터미널에서 시나리오 A를 실행하면 `REPLICAS`가 최대 5까지 증가한 뒤, 부하가 사라지면 다시 1로 축소됩니다.

```bash
BASE_URL="http://$LB_HOST" ./loadtest/run-cpu-test.sh unauthorized
```

## Datadog 로그 수집

Datadog Agent가 컨테이너 stdout/stderr를 자동 수집하도록 Helm 차트를 설치합니다.

```bash
# 1) API Key를 Kubernetes Secret으로 저장 (평문 저장 금지)
export DD_API_KEY=<YOUR_DATADOG_API_KEY>
kubectl create secret generic datadog-secret \
  --from-literal=api-key="$DD_API_KEY" \
  --dry-run=client -o yaml | kubectl apply -f -
unset DD_API_KEY

# 2) Helm 차트 설치/업그레이드
helm repo add datadog https://helm.datadoghq.com
helm repo update

helm upgrade --install datadog-agent datadog/datadog \
  --set datadog.apiKeyExistingSecret=datadog-secret \
  --set datadog.logs.enabled=true \
  --set datadog.logs.containerCollectAll=true \
  --set clusterAgent.enabled=true \
  --set clusterAgent.metricsProvider.enabled=true

# 3) 확인
helm status datadog-agent
kubectl get pods -A | grep datadog
```

Log Explorer에서 `service:loadtest-demo`로 검색합니다. 태그가 다르게 붙어 있으면 `kube_deployment:loadtest-demo`로 넓게 검색하세요.

`DD_LOG_LEVEL=critical`은 **Agent 자체 로그**만 줄입니다. 애플리케이션 로그 필터로 사용하면 안 됩니다.

## Datadog Monitor·Dashboard 구성

세부 자산 정의와 적용 스크립트는 [`datadog/README.md`](datadog/README.md)를 참고하세요.

### 언어와 태그 정책

- 기계 처리용 JSON 필드, 이벤트 코드, Metric 이름/태그 키: 영문 ASCII
- 사람이 읽는 `message`, 한글 요약 로그, Monitor 이름과 설명: 한글
- Metric 태그: `cluster`, `namespace`, `deployment`, `test_type` (저카디널리티 4개)
- 로그 전용 속성(태그 아님): `test_id`, `pod_name`, `kube_node`, `host`

### 자산 세 개

| 자산 | 역할 |
|---|---|
| `sol-CPU 부하 요청 감지` (id 307503527) | `loadtest.cpu.requests >= 1` in last 5m (Composite 입력) |
| `sol-승인된 시험 진행 신호 감지` (id 307503534) | `loadtest.lifecycle.start + heartbeat >= 1` in last 2m (Composite 입력) |
| `sol-승인되지 않은 CPU 부하 Composite Monitor (v2 Heartbeat)` (id 307503578) | `307503527 && !307503534` — **유일한 이메일 알림 대상** |

Dashboard: `sol-시험 수명주기 및 Composite 모니터링` (id `zae-4wz-5e8`).

### 자산 상태

이미 US1(MSY org)에 모두 배포된 상태입니다. Log-based Metric 4개, Monitor 3개, Dashboard 1개.

- `datadog/apply-us1.sh` 는 참고용이며 **재실행하지 마세요** (create-only, 중복 생성됨).
- 변경은 Datadog UI 또는 `dd-us1-dpn` MCP의 `update_datadog_monitor`, `upsert_datadog_dashboard` 로 수행합니다.

## 환경변수

### 애플리케이션

| 변수 | 기본값 | 설명 |
|---|---|---|
| `KUBE_CLUSTER_NAME` | `unknown` | 저카디널리티 Metric 태그 |
| `POD_NAMESPACE` | `unknown` | Kubernetes namespace (downward API) |
| `KUBE_DEPLOYMENT` | `loadtest-demo` | Deployment 이름 |
| `POD_NAME` | `HOSTNAME` 또는 `unknown` | 로그 속성 |
| `KUBE_NODE_NAME` | `unknown` | 노드 이름 (downward API) |
| `DD_HOSTNAME` | `KUBE_NODE_NAME` | Datadog Host 신원 |

### `run-cpu-test.sh`

| 변수 | 기본값 | 설명 |
|---|---|---|
| `BASE_URL` | 필수 | 대상 애플리케이션 주소 |
| `TEST_ID` | `<mode>-<unix_ts>` | 테스트 식별자 |
| `TEST_TYPE` | `demo` | allowed-test-types 목록에 포함되어야 함 |

### AWS/ECR 문서 예제

| 변수 | 예 | 설명 |
|---|---|---|
| `AWS_ACCOUNT_ID` | `<YOUR_AWS_ACCOUNT_ID>` | AWS 계정 |
| `AWS_REGION` | `ap-northeast-2` | ECR/EKS Region |
| `ECR_REPOSITORY` | `loadtest-demo` | Repository 이름 |
| `IMAGE_TAG` | `v3.2` | 이미지 태그 |
| `EKS_CLUSTER_NAME` | `<YOUR_EKS_CLUSTER_NAME>` | EKS 클러스터 이름 |

## 문제 해결

### `/hello`가 404

- 실제로 8080에서 실행 중인지 확인 (`curl -v http://localhost:8080/hello`)
- `LoadController`가 `com.example.loadtest_demo` 하위에 있는지 확인
- Method는 `GET`, `/load/*`, `/cpu` 모두 `GET`

### `ImagePullBackOff` / `ErrImagePull`

- ECR Repository 이름/태그가 Deployment와 일치하는지
- 이미지가 Push되었는지, EKS Node IAM Role에 ECR Pull 권한이 있는지
- `no match for platform in manifest` → 다음 명령으로 재빌드/Push

```bash
docker buildx build --platform linux/amd64 -t "$ECR_IMAGE" --push .
```

### `EXTERNAL-IP`가 `Pending`

- Public Subnet에 `kubernetes.io/role/elb=1` 태그 있는지
- Service에 `service.beta.kubernetes.io/aws-load-balancer-scheme: "internet-facing"` 있는지
- AWS Load Balancer Controller 사용 시 추가 IAM/annotation 필요

### Datadog에 로그가 안 보임

1. `datadog.logs.enabled=true`, `datadog.logs.containerCollectAll=true`
2. Node Agent DaemonSet이 모든 노드에서 Running
3. `/var/log/pods`, `/var/log/containers` mount 확인
4. Log Explorer 시간 범위/조직 확인
5. `service:loadtest-demo`가 없으면 `kube_deployment:loadtest-demo`로 넓게 검색

### Tomcat의 `Http11Processor` 예외 로그가 수집됨

`0x16 0x03 0x01`로 시작하는 요청은 HTTP 포트로 들어온 HTTPS 요청입니다. 인터넷 공개 LoadBalancer라 스캐너가 자주 두드립니다. Datadog Log Pipeline이나 Agent 필터로 걸러낼 수 있지만, 진짜 ERROR까지 지우지 않도록 주의하세요.

## 보안 및 비용 주의사항

현재 프로젝트는 데모입니다.

- `/cpu`, `/load/*`에 인증 없음
- 인터넷 공개 LoadBalancer (실제 클러스터에서는 비용상 삭제됨)
- HPA 목표 CPU 10% (관찰 편의)
- 최대 5개 파드로 스케일아웃 가능
- TLS/HTTPS 없음, Rate Limit 없음
- Datadog 로그 보존과 Monitor 알림에 비용 발생 가능

운영 이전에 필요한 최소 조치:

1. `/cpu`, `/load/*` 인증·인가
2. Security Group / Ingress에서 접근 IP 제한
3. TLS 인증서와 HTTPS listener
4. Rate Limit 및 요청 Timeout
5. HPA 최대치, CPU/Memory limit 재검토
6. AWS Budget/Cost Anomaly Detection
7. Datadog 로그 필터·보존·알림 대상 재검토
8. Secret Manager 또는 External Secrets

테스트 종료 후 리소스 정리:

```bash
kubectl delete -f kubernetes/hpa.yaml
kubectl delete -f kubernetes/service.yaml
kubectl delete -f kubernetes/deployment.yaml
```

ECR 이미지, Datadog Agent, EKS 클러스터 삭제는 다른 워크로드 사용 여부를 확인한 뒤 결정하세요.
