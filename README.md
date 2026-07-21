# loadtest-demo

Spring Boot 애플리케이션에 의도적으로 CPU 부하를 발생시키고, Kubernetes HPA의 자동 확장/축소와 Datadog 로그 기반 모니터링을 확인하는 데모 프로젝트입니다.

이 문서는 처음 프로젝트를 접한 사람도 다음 작업을 순서대로 수행할 수 있도록 설명합니다.

1. 로컬에서 애플리케이션 실행
2. API 동작 확인
3. k6로 승인된 CPU 부하테스트 실행
4. `linux/amd64` Docker 이미지 빌드 및 Amazon ECR Push
5. Amazon EKS 배포 및 HPA 확인
6. Datadog 로그 수집 및 Composite Monitor 구성

> [!WARNING]
> `/cpu`는 인증 없이 큰 CPU 연산을 실행합니다. 현재 Service도 인터넷 공개형 LoadBalancer이므로 학습·검증 환경에서만 사용하세요. 운영 환경에서는 인증, 접근 IP 제한, Rate Limit 및 비용 제한을 반드시 추가해야 합니다. 또한, 현재 loadtest-demo에 대한 로드밸런서는 삭제한 상태이며, 관리자가 필요시 kubectl apply -f kubernetes/service.yaml로 복구하겠습니다.

## 목차

- [구성 및 동작 원리](#구성-및-동작-원리)
- [기술 스택](#기술-스택)
- [프로젝트 구조](#프로젝트-구조)
- [사전 준비](#사전-준비)
- [로컬 실행](#로컬-실행)
- [API 사용법](#api-사용법)
- [애플리케이션 로그](#애플리케이션-로그)
- [k6 부하테스트](#k6-부하테스트)
- [Docker 이미지 빌드](#docker-이미지-빌드)
- [Amazon ECR Push](#amazon-ecr-push)
- [Amazon EKS 배포](#amazon-eks-배포)
- [HPA 확인](#hpa-확인)
- [Datadog 로그 수집](#datadog-로그-수집)
- [Datadog Monitor 구성](#datadog-monitor-구성)
- [환경변수](#환경변수)
- [문제 해결](#문제-해결)
- [보안 및 비용 주의사항](#보안-및-비용-주의사항)

## 구성 및 동작 원리

```mermaid
flowchart LR
    U[사용자 또는 k6] --> NLB[AWS LoadBalancer]
    NLB --> SVC[Kubernetes Service]
    SVC --> POD[loadtest-demo Pod]
    POD -->|CPU 사용량 증가| HPA[Kubernetes HPA]
    HPA -->|replicas 1~5 조정| POD
    POD -->|stdout/stderr| DD[Datadog Agent]
    DD --> LOGS[Datadog Logs]
    LOGS --> MON[Log Monitor + Composite Monitor]
```
정상적인 부하테스트는 다음 순서로 동작합니다.

1. `POST /load/start`로 승인된 테스트 시작 로그를 남깁니다.
2. k6가 `GET /cpu`를 반복 호출합니다.
3. CPU 사용률이 HPA 기준을 초과하면 Pod가 증가합니다.
4. 테스트가 끝나면 `POST /load/end`로 종료 로그를 남깁니다.
5. 부하가 감소하면 HPA가 Pod 수를 다시 줄입니다.

`/load/start` 없이 `/cpu`만 직접 호출하면 Datadog Composite Monitor가 승인되지 않은 CPU 부하로 판단할 수 있습니다.

## 기술 스택

| 구분 | 기술/버전 | 설명 |
|---|---|---|
| 애플리케이션 | Spring Boot 4.1.0 | REST API 및 Actuator |
| 언어 | Java 21 | `pom.xml`의 컴파일 대상 버전 |
| Maven | Maven Wrapper 3.9.16 | 별도 Maven 설치 없이 `./mvnw` 사용 |
| 컨테이너 런타임 | Eclipse Temurin JDK 23 | Docker 이미지의 Java 런타임 |
| 부하테스트 | k6 | 단계별 가상 사용자와 CPU 요청 생성 |
| 컨테이너 | Docker Buildx | EKS 노드용 `linux/amd64` 이미지 생성 |
| 오케스트레이션 | Kubernetes / Amazon EKS | Deployment, Service, HPA 실행 |
| 이미지 저장소 | Amazon ECR | Docker 이미지 저장 |
| 모니터링 | Datadog | 컨테이너 로그 수집 및 Monitor 알림 |

JDK 23 런타임은 Java 21로 컴파일된 애플리케이션을 실행할 수 있습니다. 로컬 빌드에는 JDK 21 이상이 필요하지만, 프로젝트 기준 버전인 JDK 21 사용을 권장합니다.

## 프로젝트 구조

```text
loadtest-demo/
├── Dockerfile
├── pom.xml
├── mvnw / mvnw.cmd
├── src/
│   ├── main/
│   │   ├── java/com/example/loadtest_demo/
│   │   │   ├── LoadtestDemoApplication.java
│   │   │   ├── controller/LoadController.java
│   │   │   └── monitoring/PodLifecycleLogger.java
│   │   └── resources/application.yaml
│   └── test/java/.../LoadtestDemoApplicationTests.java
├── loadtest/
│   ├── cpu-test.js
│   └── run-cpu-test.sh
└── kubernetes/
    ├── deployment.yaml
    ├── service.yaml
    └── hpa.yaml
```

패키지 이름은 반드시 `com.example.loadtest_demo` 또는 그 하위 패키지여야 합니다. 메인 클래스의 컴포넌트 스캔 범위를 벗어나면 Controller와 Component가 등록되지 않습니다.

## 사전 준비

### 1. 기본 도구

로컬 실행만 할 경우 다음 도구가 필요합니다.

- Git
- JDK 21
- `curl`
- 인터넷 연결: 최초 Maven 의존성 다운로드에 필요

Docker/EKS/Datadog 단계까지 진행하려면 다음 도구도 필요합니다.

- Docker Desktop: Buildx 포함, 실행 중이어야 함
- AWS CLI v2
- `kubectl`
- Helm 3
- k6

macOS와 Homebrew를 사용한다면 다음과 같이 설치할 수 있습니다.

```bash
brew install openjdk@21 awscli kubectl helm k6
brew install --cask docker
```

설치 후 Docker Desktop을 한 번 실행하고 다음 명령으로 확인합니다.

```bash
java -version
docker version
docker buildx version
aws --version
kubectl version --client
helm version
k6 version
```

Maven은 별도로 설치하지 않아도 됩니다. `./mvnw`가 Maven 3.9.16을 내려받아 사용합니다.

### 2. AWS 사전 조건

EKS까지 배포하려면 다음 항목이 준비되어 있어야 합니다.

- AWS 계정과 유효한 IAM 자격 증명
- Docker 이미지를 저장할 ECR Repository
- Kubernetes API에 접근 가능한 EKS Cluster
- `amd64` 아키텍처의 EKS Worker Node
- CPU Metrics를 제공하는 Metrics Server
- 인터넷 공개 NLB를 배치할 Public Subnet
- ECR Push 및 EKS 접근에 필요한 IAM 권한

AWS 자격 증명은 다음 명령으로 확인합니다.

```bash
aws sts get-caller-identity
```

EKS kubeconfig를 구성합니다.

```bash
export AWS_REGION=ap-northeast-2
export EKS_CLUSTER_NAME=<YOUR_EKS_CLUSTER_NAME>
aws eks update-kubeconfig \
  --region "$AWS_REGION" \
  --name "$EKS_CLUSTER_NAME"

kubectl cluster-info
kubectl get nodes -o wide
```

### 3. Datadog 사전 조건

Datadog 로그 수집을 사용하려면 다음 항목이 필요합니다.

- Datadog 조직
- 해당 조직의 Datadog API Key
- EKS Cluster에 Helm Chart를 설치할 권한
- Datadog Agent가 Datadog endpoint에 접근할 수 있는 아웃바운드 네트워크

API Key는 Git, README, 셸 스크립트 또는 Kubernetes YAML에 평문으로 저장하지 마세요.

## 로컬 실행

### 1. 저장소 받기

```bash
git clone <YOUR_GITHUB_REPOSITORY_URL>
cd loadtest-demo
chmod +x mvnw loadtest/run-cpu-test.sh
```

이미 저장소를 받은 상태라면 프로젝트 루트로 이동합니다.

```bash
cd /path/to/loadtest-demo
```

### 2. 테스트 및 빌드

```bash
./mvnw clean test
./mvnw clean package
```

성공하면 다음 JAR가 생성됩니다.

```text
target/loadtest-demo-0.0.1-SNAPSHOT.jar
```

### 3. 애플리케이션 실행

Maven으로 실행:

```bash
./mvnw spring-boot:run
```

또는 빌드된 JAR로 실행:

```bash
java -jar target/loadtest-demo-0.0.1-SNAPSHOT.jar
```

기본 포트는 `8080`입니다. 별도 터미널에서 확인합니다.

```bash
curl http://localhost:8080/hello
```

정상 응답:

```text
Hello World
```

## API 사용법

| Method | Path | 파라미터 | 설명 |
|---|---|---|---|
| `GET` | `/hello` | 없음 | 애플리케이션 동작 확인 |
| `POST` | `/load/start` | `testId` 필수 | 승인된 부하테스트 시작 로그 기록 |
| `GET` | `/cpu` | `testId` 선택 | CPU 집약 연산 실행 |
| `POST` | `/load/end` | `testId` 필수 | 부하테스트 종료 로그 기록 |

`testId`는 영문 대소문자, 숫자, `.`, `_`, `-`만 사용할 수 있으며 길이는 1~64자입니다.

```text
[A-Za-z0-9._-]{1,64}
```

잘못된 `testId`는 HTTP `400 Bad Request`를 반환합니다. `/cpu`의 기본 `testId`는 `unregistered`입니다.

### 수동 호출 예제

```bash
export BASE_URL=http://localhost:8080
export TEST_ID=manual-$(date +%s)

curl -X POST "$BASE_URL/load/start?testId=$TEST_ID"
curl "$BASE_URL/cpu?testId=$TEST_ID"
curl -X POST "$BASE_URL/load/end?testId=$TEST_ID"
```

> [!CAUTION]
> `/cpu` 한 번은 `0`부터 `499,999,999`까지 반복 계산합니다. 응답이 오래 걸리고 CPU 사용량이 크게 증가하는 것이 정상입니다.

## 애플리케이션 로그

애플리케이션은 다음 한글 이벤트를 stdout/stderr에 기록합니다.

```text
부하테스트 시작 - 테스트ID: ..., 파드명: ...
부하테스트 종료 - 테스트ID: ..., 파드명: ...
CPU 부하테스트 요청 시작 - 테스트ID: ..., 파드명: ...
CPU 부하테스트 요청 종료 - 테스트ID: ..., 파드명: ..., 실행시간: ...ms
파드 시작 - 파드명: ...
파드 종료 - 파드명: ...
```

Pod 이름은 Kubernetes가 컨테이너에 자동으로 설정하는 `HOSTNAME` 환경변수에서 가져옵니다. 로컬에서는 값이 없을 경우 `unknown`을 사용합니다.

Spring/Tomcat의 일반 INFO 로그를 줄이고 사용자 이벤트 로그는 유지하려면 `application.yaml`에 다음 설정을 선택적으로 추가할 수 있습니다.

```yaml
logging:
  level:
    root: ERROR
    com.example.loadtest_demo: INFO
```

Spring Boot/SLF4J에는 `CRITICAL` 레벨이 없으며 `ERROR`가 가장 가까운 레벨입니다. Datadog Agent의 `DD_LOG_LEVEL`은 Agent 자체 로그 설정이므로 애플리케이션 로그 필터로 사용하면 안 됩니다.
## k6 부하테스트

### 권장 실행 방법

이 프로젝트에서는 `k6 run`을 직접 실행하는 것보다 래퍼 스크립트를 사용하는 것을 권장합니다.

```bash
./loadtest/run-cpu-test.sh
```

원격 EKS LoadBalancer를 대상으로 실행하려면 다음과 같이 지정합니다.

```bash
BASE_URL=http://<LOAD_BALANCER_HOSTNAME> \
  ./loadtest/run-cpu-test.sh
```

테스트 ID를 직접 지정할 수도 있습니다.

```bash
BASE_URL=http://<LOAD_BALANCER_HOSTNAME> \
TEST_ID=my-load-test-001 \
  ./loadtest/run-cpu-test.sh
```

래퍼 스크립트는 다음 순서로 동작합니다.

1. 고유한 `TEST_ID` 생성
2. `/load/start` 호출
3. `EXTERNAL_LIFECYCLE=true`로 k6 실행
4. 정상 종료, 첫 번째 `Ctrl+C` 또는 `SIGTERM` 발생 시 `/load/end` 호출
5. 종료 신호 중복 전송 방지

현재 k6 단계는 다음과 같습니다.

| 단계 | 시간 | 목표 VU |
|---|---:|---:|
| 증가 | 1분 | 1 |
| 유지/증가 | 3분 | 2 |
| 감소 | 1분 | 0 |

`SIGKILL`(`kill -9`), 시스템 강제 종료, 네트워크 단절 상황에서는 `/load/end` 호출을 보장할 수 없습니다.

### k6 직접 실행

다음 명령도 가능하지만 중단 시 종료 marker 보장 수준이 낮으므로 권장하지 않습니다.

```bash
BASE_URL=http://localhost:8080 k6 run loadtest/cpu-test.js
```

스크립트 자체의 `setup()`과 `teardown()`이 `/load/start`, `/load/end`를 호출합니다. 래퍼 사용 시에는 `EXTERNAL_LIFECYCLE=true`가 설정되어 중복 호출을 막습니다.

## Docker 이미지 빌드

### 1. JAR 생성

Dockerfile은 이미 생성된 JAR를 복사하므로 먼저 Maven 빌드가 필요합니다.

```bash
./mvnw clean package
```

### 2. 반드시 AMD64 이미지로 빌드

Apple Silicon Mac에서 기본 빌드를 하면 `linux/arm64` 이미지가 만들어질 수 있습니다. EKS 노드가 `amd64`이면 다음 오류가 발생합니다.

```text
no match for platform in manifest
```

Dockerfile의 `FROM --platform=linux/amd64`만 의존하지 말고 빌드 명령에도 플랫폼을 지정해야 합니다.

```bash
export IMAGE_TAG=v2.3

docker buildx build \
  --platform linux/amd64 \
  --tag "loadtest-demo:$IMAGE_TAG" \
  --load \
  .
```

로컬 이미지의 플랫폼을 확인합니다.

```bash
docker image inspect "loadtest-demo:$IMAGE_TAG" \
  --format '{{.Os}}/{{.Architecture}}'
```

정상 결과:

```text
linux/amd64
```

`docker build -t loadtest-demo_v1.0 .`처럼 콜론 없이 이름을 작성하면 Docker는 태그를 생략한 것으로 판단해 자동으로 `:latest`를 붙입니다. 버전 태그는 다음처럼 콜론으로 구분합니다.

```bash
docker buildx build --platform linux/amd64 \
  -t loadtest-demo:v1.0 --load .
```

## Amazon ECR Push

아래 값은 자신의 AWS 환경에 맞게 설정합니다.

```bash
export AWS_ACCOUNT_ID=<YOUR_AWS_ACCOUNT_ID>
export AWS_REGION=ap-northeast-2
export ECR_REPOSITORY=loadtest-demo
export IMAGE_TAG=v2.3
export ECR_REGISTRY="$AWS_ACCOUNT_ID.dkr.ecr.$AWS_REGION.amazonaws.com"
export ECR_IMAGE="$ECR_REGISTRY/$ECR_REPOSITORY:$IMAGE_TAG"
```

ECR Repository가 없다면 한 번만 생성합니다.

```bash
aws ecr create-repository \
  --repository-name "$ECR_REPOSITORY" \
  --region "$AWS_REGION"
```

Docker를 ECR에 로그인합니다.

```bash
aws ecr get-login-password --region "$AWS_REGION" \
  | docker login \
      --username AWS \
      --password-stdin "$ECR_REGISTRY"
```

로컬 이미지에 ECR용 태그를 추가하고 Push합니다.

```bash
docker tag "loadtest-demo:$IMAGE_TAG" "$ECR_IMAGE"
docker push "$ECR_IMAGE"
```

`docker tag`는 기존 태그를 삭제하지 않습니다. 동일한 Image ID에 새로운 별칭을 추가하므로 로컬에는 두 태그가 함께 존재합니다.

ECR에 등록된 이미지와 플랫폼을 확인합니다.

```bash
aws ecr describe-images \
  --repository-name "$ECR_REPOSITORY" \
  --image-ids imageTag="$IMAGE_TAG" \
  --region "$AWS_REGION"

docker buildx imagetools inspect "$ECR_IMAGE"
```

로컬 저장 없이 한 번에 ECR로 Push하려면 로그인 후 다음 방식도 사용할 수 있습니다.

```bash
docker buildx build \
  --platform linux/amd64 \
  --tag "$ECR_IMAGE" \
  --push \
  .
```

## Amazon EKS 배포

### 1. 이미지 주소 변경

`kubernetes/deployment.yaml`의 `image`를 방금 Push한 ECR 이미지로 변경합니다.

```yaml
containers:
  - name: loadtest-demo
    image: <AWS_ACCOUNT_ID>.dkr.ecr.ap-northeast-2.amazonaws.com/loadtest-demo:<IMAGE_TAG>
```

현재 매니페스트는 다음 리소스 정책을 사용합니다.

| 항목 | 값 |
|---|---:|
| Pod 초기 개수 | 1 |
| CPU request | 200m |
| CPU limit | 500m |
| Memory request | 256Mi |
| Memory limit | 512Mi |
| HPA 최소/최대 Pod | 1 / 5 |
| HPA 목표 CPU 사용률 | 10% |

목표 CPU 10%는 확장 동작을 쉽게 관찰하기 위한 매우 낮은 데모 값입니다.

### 2. Kubernetes 리소스 적용

```bash
kubectl apply -f kubernetes/deployment.yaml
kubectl apply -f kubernetes/service.yaml
kubectl apply -f kubernetes/hpa.yaml
```

Rollout 완료를 확인합니다.

```bash
kubectl rollout status deployment/loadtest-demo --timeout=5m
kubectl get deployment,pods,service,hpa
```

애플리케이션 로그를 확인합니다.

```bash
kubectl logs -l app=loadtest-demo --tail=100 --prefix
```

### 3. 외부 접속 주소 확인

Service는 `LoadBalancer` 타입이며 인터넷 공개 방식입니다.

```bash
kubectl get service loadtest-demo -w
```

`EXTERNAL-IP`에 AWS LoadBalancer hostname이 표시되면 `Ctrl+C`로 대기를 종료합니다.

```bash
export LB_HOST=$(kubectl get service loadtest-demo \
  -o jsonpath='{.status.loadBalancer.ingress[0].hostname}')

curl "http://$LB_HOST/hello"
```

현재 Service는 HTTP `80`을 컨테이너의 HTTP `8080`으로 전달합니다. HTTPS listener나 TLS 인증서는 구성되어 있지 않습니다. `https://`로 접근하면 TLS ClientHello가 HTTP 포트에 전달되어 Tomcat에 다음 형태의 로그가 발생할 수 있습니다.

```text
Invalid character found in method name [0x16 0x03 0x01 ...]
```

이는 HTTP 포트에 HTTPS 요청이 들어왔다는 뜻입니다. 현재 구성에서는 반드시 `http://`를 사용하세요.

### 4. Public Subnet 태그

`EXTERNAL-IP`가 계속 `Pending`이고 subnet 관련 Event가 발생하면 Public Subnet에 다음 태그가 있어야 합니다.

```text
kubernetes.io/role/elb = 1
```

Service에도 다음 annotation이 포함되어 있어야 합니다.

```yaml
service.beta.kubernetes.io/aws-load-balancer-scheme: "internet-facing"
```

AWS Load Balancer Controller 또는 EKS의 LoadBalancer 구현 방식에 따라 추가 annotation이나 IAM 권한이 필요할 수 있습니다.

## HPA 확인

Metrics API가 정상인지 먼저 확인합니다.

```bash
kubectl top nodes
kubectl top pods
kubectl get apiservice v1beta1.metrics.k8s.io
```

HPA 상태를 지속적으로 확인합니다.

```bash
kubectl get hpa loadtest-demo-hpa -w
```

다른 터미널에서 권장 k6 래퍼를 실행하면 CPU 부하에 따라 `REPLICAS`가 최대 5까지 증가한 뒤 테스트 종료 후 다시 감소합니다.

```bash
BASE_URL="http://$LB_HOST" ./loadtest/run-cpu-test.sh
```

HPA의 `averageUtilization`은 컨테이너의 실제 CPU 사용량을 `resources.requests.cpu`와 비교해 계산합니다. 따라서 Deployment의 CPU request를 제거하면 현재 Resource 기반 HPA가 정상 동작하지 않을 수 있습니다.
## Datadog 로그 수집

이 프로젝트의 애플리케이션 로그는 컨테이너 stdout/stderr로 출력됩니다. Datadog Agent에서 전체 컨테이너 로그 수집을 활성화하면 별도 파일 로그 설정 없이 수집할 수 있습니다.

### 1. API Key를 Kubernetes Secret으로 저장

Datadog API Key를 현재 셸에만 환경변수로 설정합니다.

```bash
export DD_API_KEY=<YOUR_DATADOG_API_KEY>
```

Secret을 생성하거나 갱신합니다.

```bash
kubectl create secret generic datadog-secret \
  --from-literal=api-key="$DD_API_KEY" \
  --dry-run=client \
  -o yaml \
  | kubectl apply -f -
```

이후 셸에서 값을 제거할 수 있습니다.

```bash
unset DD_API_KEY
```

### 2. Datadog Helm Chart 설치

```bash
helm repo add datadog https://helm.datadoghq.com
helm repo update

helm upgrade --install datadog-agent datadog/datadog \
  --set datadog.apiKeyExistingSecret=datadog-secret \
  --set datadog.logs.enabled=true \
  --set datadog.logs.containerCollectAll=true \
  --set clusterAgent.enabled=true \
  --set clusterAgent.metricsProvider.enabled=true
```

기존 Release가 별도 values로 관리되고 있다면 `--reuse-values` 또는 별도 `values.yaml`을 사용하세요. 명령줄의 `--set`만 사용하는 것보다 버전 관리 가능한 values 파일을 권장하지만 API Key 자체는 파일에 넣지 않아야 합니다.

Datadog Pod를 확인합니다.

```bash
helm status datadog-agent
kubectl get pods -A | grep datadog
kubectl get daemonset,deployment -A | grep datadog
```

일반적으로 다음 구성 요소가 보입니다.

- **Node Agent**: 각 Worker Node에서 로그, 인프라 메트릭 등을 수집하는 DaemonSet
- **Cluster Agent**: Kubernetes Cluster 수준 메타데이터 및 External Metrics 등을 처리
- **Datadog Operator**: Operator 방식으로 설치한 경우 Datadog 리소스 수명주기를 관리

따라서 Datadog 관련 Pod가 여러 개 보이는 것은 정상일 수 있습니다.

### 3. 로그 수집 확인

Node Agent 환경변수를 확인합니다.

```bash
kubectl get daemonset -A -o yaml | grep -E \
  'DD_LOGS_ENABLED|DD_LOGS_CONFIG_CONTAINER_COLLECT_ALL'
```

다음 값이 활성화되어야 합니다.

```text
DD_LOGS_ENABLED=true
DD_LOGS_CONFIG_CONTAINER_COLLECT_ALL=true
```

Node Agent에는 일반적으로 다음 HostPath가 mount되어야 합니다.

```text
/var/log/pods
/var/log/containers
/var/lib/docker/containers
```

Datadog Log Explorer에서 다음 조건으로 검색합니다.

```text
service:loadtest-demo
```

환경에 따라 service 자동 태깅 결과가 다를 수 있으므로 결과가 없으면 먼저 다음처럼 넓게 검색해 실제 `service`, `container_name`, `kube_deployment` 태그를 확인하세요.

```text
kube_deployment:loadtest-demo
```

`DD_LOG_LEVEL=critical`은 Datadog Agent 자신의 로그만 줄입니다. 애플리케이션 로그 수집 필터로 사용하지 마세요.

## Datadog Monitor 구성

이 프로젝트에서는 단순한 Log Monitor 두 개와 Composite Monitor 한 개를 조합합니다. Monitor 이름은 모두 `sol-`로 시작합니다.

### 1. 승인된 부하테스트 구간

- 이름: `sol-승인된 부하테스트 구간`
- 대상: `부하테스트 시작 -` 로그
- 평가 구간: 최근 20분
- 조건: 로그가 1건 이상이면 Alert

Datadog Monitor Query 예시:

```text
logs("service:loadtest-demo \"부하테스트 시작 -\"")
  .index("*")
  .rollup("count")
  .last("20m") > 0
```

이 Monitor의 Alert는 장애가 아니라 **현재 승인된 테스트 구간이라는 상태 신호**입니다.

### 2. CPU 부하 요청 감지

- 이름: `sol-CPU 부하 요청 감지`
- 대상: `CPU 부하테스트 요청 시작 -` 로그
- 평가 구간: 최근 5분
- 조건: 로그가 1건 이상이면 Alert
- 권장 Evaluation Delay: 60초

Query 예시:

```text
logs("service:loadtest-demo \"CPU 부하테스트 요청 시작 -\"")
  .index("*")
  .rollup("count")
  .last("5m") > 0
```

### 3. 승인되지 않은 CPU 부하 Composite Monitor

- 이름: `sol-승인되지 않은 CPU 부하 Composite Monitor`
- 조건: CPU 요청은 감지되었지만 승인된 테스트 구간은 아님

각 Log Monitor를 생성하면 Datadog이 Monitor ID를 발급합니다. 실제 ID로 다음 Query를 작성합니다.

```text
<CPU_MONITOR_ID> && !<APPROVED_LOAD_TEST_MONITOR_ID>
```

알림 수신자는 Composite Monitor에만 등록합니다. 하위 Log Monitor에는 이메일, Slack 등의 실제 알림 대상을 등록하지 않는 것을 권장합니다.

동작 예시는 다음과 같습니다.

| 상황 | 승인 Monitor | CPU Monitor | Composite | 실제 알림 |
|---|---|---|---|---|
| 래퍼로 정상 k6 실행 | Alert | Alert | OK | 없음 |
| `/load/start` 없이 `/cpu` 직접 호출 | OK | Alert | Alert | 발생 |
| CPU 로그가 최근 5분에서 사라짐 | 상황에 따라 다름 | OK | OK | 자동 복구 |

Monitor 평가 주기와 Evaluation Delay 때문에 CPU Alert는 마지막 요청 후 약 5~7분 뒤 복구될 수 있습니다. Monitor가 이미 Alert 상태인 동안 `/cpu`를 다시 호출해도 매 요청마다 신규 알림이 발송되는 것은 아닙니다. Renotify 설정을 별도로 켠 경우에는 반복 알림이 발생할 수 있습니다.

현재 구조는 `testId`별로 Monitor 상태를 엄격히 연결하지 않는 간단한 데모 방식입니다. 동시에 여러 테스트를 실행하거나 운영 수준의 상관관계가 필요하다면 JSON 구조화 로그와 `testId` facet/grouping을 추가해야 합니다.

## 환경변수

### 애플리케이션

| 변수 | 기본값 | 설명 |
|---|---|---|
| `HOSTNAME` | `unknown` | 로그에 기록할 Pod 이름. Kubernetes에서 자동 설정 |

### k6 및 래퍼 스크립트

| 변수 | 기본값 | 설명 |
|---|---|---|
| `BASE_URL` | 스크립트에 지정된 기본 LoadBalancer URL | 호출 대상 애플리케이션 주소 |
| `TEST_ID` | `k6-<Unix timestamp>` | 테스트 식별자 |
| `EXTERNAL_LIFECYCLE` | 미설정 | `true`이면 JS의 setup/teardown marker 호출 생략 |

`EXTERNAL_LIFECYCLE`는 래퍼가 내부적으로 사용합니다. 일반 사용자가 직접 설정할 필요는 없습니다.

### AWS/ECR 문서 예제

| 변수 | 예시 | 설명 |
|---|---|---|
| `AWS_ACCOUNT_ID` | `<YOUR_AWS_ACCOUNT_ID>` | AWS 계정 ID |
| `AWS_REGION` | `ap-northeast-2` | ECR/EKS Region |
| `ECR_REPOSITORY` | `loadtest-demo` | ECR Repository 이름 |
| `IMAGE_TAG` | `v2.3` | 배포할 이미지 버전 |
| `EKS_CLUSTER_NAME` | `<YOUR_EKS_CLUSTER_NAME>` | EKS Cluster 이름 |

## 문제 해결

### `/hello`가 404 또는 응답하지 않음

1. 애플리케이션이 실제로 `8080`에서 실행 중인지 확인합니다.
2. `LoadController`가 메인 패키지 `com.example.loadtest_demo`의 하위에 있는지 확인합니다.
3. 요청 Method가 `GET`인지 확인합니다.

```bash
curl -v http://localhost:8080/hello
```

`/load/start`와 `/load/end`는 `POST`, `/hello`와 `/cpu`는 `GET`입니다. Method가 다르면 `405 Method Not Allowed`가 발생할 수 있습니다.

### `ImagePullBackOff` / `ErrImagePull`

Pod Event를 먼저 확인합니다.

```bash
kubectl describe pod <POD_NAME>
```

주요 원인:

- Deployment의 Repository 이름 또는 태그가 ECR과 다름
- 이미지를 Push하지 않음
- EKS Node IAM Role에 ECR Pull 권한이 없음
- ECR Region 또는 AWS Account가 다름
- `arm64` 이미지를 `amd64` Node에서 실행

다음 오류는 아키텍처 불일치입니다.

```text
no match for platform in manifest
```

반드시 다음 옵션으로 다시 빌드하고 Push합니다.

```bash
docker buildx build --platform linux/amd64 \
  -t "$ECR_IMAGE" --push .
```

### `EXTERNAL-IP`가 `Pending`

Service Event를 확인합니다.

```bash
kubectl describe service loadtest-demo
```

Public Subnet에 다음 태그가 있는지 확인합니다.

```text
kubernetes.io/role/elb=1
```

Service annotation도 확인합니다.

```yaml
service.beta.kubernetes.io/aws-load-balancer-scheme: "internet-facing"
```

### `kubectl top pods`에서 Metrics API 오류

```bash
kubectl get apiservice v1beta1.metrics.k8s.io -o yaml
kubectl get deployment,service,endpoints -n kube-system | grep metrics-server
kubectl logs -n kube-system deployment/metrics-server
```

`MissingEndpoints`라면 Metrics Server Service selector와 Pod label이 일치하는지 확인합니다. EKS Add-on이 관리하는 리소스를 직접 patch하면 Add-on 재조정 시 원복될 수 있으므로 가능하면 Add-on 설정 또는 관리형 설치를 수정하세요.

### Datadog에 로그가 보이지 않음

확인 순서:

1. `datadog.logs.enabled=true`
2. `datadog.logs.containerCollectAll=true`
3. Node Agent가 모든 Node에서 Running인지 확인
4. `/var/log/pods`, `/var/log/containers` mount 확인
5. Datadog Agent Status에서 Logs Agent가 Running인지 확인
6. Log Explorer의 시간 범위와 Datadog Site/조직 확인
7. `service:loadtest-demo` 대신 `kube_deployment:loadtest-demo`로 넓게 검색

Helm 명령에서 줄 끝의 `\` 뒤에는 공백을 넣지 마세요. 잘못된 줄바꿈은 일부 `--set` 값을 누락시켜 로그 수집이 비활성화되는 원인이 될 수 있습니다.

### Tomcat의 `Http11Processor` 예외가 수집됨

다음 바이트로 시작하는 메시지는 보통 HTTP 포트에 HTTPS 요청이 들어온 경우입니다.

```text
0x16 0x03 0x01
```

외부 스캐너가 인터넷 공개 LoadBalancer를 탐색했거나 사용자가 `https://`로 잘못 요청했을 수 있습니다. 이 로그는 사용자 코드가 아니라 Spring Boot 내장 Tomcat이 출력하며, `containerCollectAll=true` 때문에 Datadog이 수집합니다.

불필요한 INFO 로그를 줄이려면 앞서 설명한 `root: ERROR`, 사용자 패키지 `INFO` 설정을 사용하세요. Datadog의 `include_at_match`로 한글 로그만 수집할 수도 있지만 실제 Java ERROR까지 버릴 수 있어 주의해야 합니다.

### k6 중단 후 종료 로그가 없음

반드시 다음 래퍼를 사용합니다.

```bash
./loadtest/run-cpu-test.sh
```

`k6 run loadtest/cpu-test.js` 직접 실행, `kill -9`, 네트워크 단절에서는 종료 로그가 보장되지 않습니다.

## 보안 및 비용 주의사항

현재 프로젝트는 동작을 쉽게 관찰하기 위한 데모이므로 다음 제한이 있습니다.

- `/cpu`에 인증/인가가 없음
- 인터넷 공개 LoadBalancer 사용
- HPA CPU 목표가 10%로 매우 낮음
- CPU 집약 요청이 최대 5개 Pod까지 확장 가능
- TLS/HTTPS가 구성되지 않음
- 요청 횟수 제한이 없음
- Datadog 로그 보존 및 Monitor 알림에 비용이 발생할 수 있음

공용 또는 운영 환경에 배포하기 전 다음 항목을 적용하세요.

1. `/cpu`, `/load/*` 인증 및 권한 검사
2. Security Group, Network Load Balancer 또는 Ingress에서 접근 IP 제한
3. TLS 인증서와 HTTPS listener 구성
4. Rate Limit 및 요청 Timeout
5. HPA 최대 Pod 수와 CPU/Memory limit 재검토
6. AWS Budget/Cost Anomaly Detection 설정
7. Datadog 로그 필터, 보존 기간 및 알림 대상 검토
8. Secret Manager, External Secrets 등의 비밀 관리 도구 사용

테스트가 끝난 뒤 비용을 막으려면 사용하지 않는 LoadBalancer와 EKS 리소스를 정리하세요.

```bash
kubectl delete -f kubernetes/hpa.yaml
kubectl delete -f kubernetes/service.yaml
kubectl delete -f kubernetes/deployment.yaml
```

ECR 이미지, Datadog Agent, EKS Cluster 삭제 여부는 다른 워크로드가 사용하는지 반드시 확인한 후 결정하세요.
