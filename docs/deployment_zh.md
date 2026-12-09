# 部署手册

[English](deployment.md) | [简体中文](deployment_zh.md)

本文档说明 DatI 的 Docker Compose 和 Kubernetes Helm 部署方式。

---

## 架构组成

Docker Compose 由两个容器服务组成，默认硬件预算适配 2C4G 规格（峰值约 2.5GB 内存）：

1. **`dati-app`（业务应用容器）**
   - **前后端一体化镜像**：基于官方多阶段 `Dockerfile` 构建并发布至 GHCR（`ghcr.io/yimindev/dati`），将前端（Vue 3 控制台）与帮助中心（VitePress）编译后的静态资源直接打入后端 Spring Boot Fat JAR，单容器运行并监听 `8085` 端口。
   - **数据持久化**：默认使用嵌入式 H2 数据库，数据持久化于 `dati_data` 卷（亦可在 `.env` 中指定外接 MySQL/PostgreSQL）。
   - **资源预算**：内存上限默认 1.5GB（JVM 堆内存自适应约 75%）。

2. **`elasticsearch`（语义检索容器）**
   - **版本与插件**：使用 `davyinsa/elasticsearch-ik:8.18.7` 镜像（预置 IK 中文分词器），与后端 ES 8 Java Client 协议对齐，监听 `9200` 端口。
   - **数据持久化**：语义索引数据持久化于 `es_data` 卷。
   - **资源预算**：内存上限默认 1GB，JVM 堆内存固定 `-Xms512m -Xmx512m`。

---

## 快速部署

进入项目根目录：
```bash
cd dati
```

### 1. 配置环境变量
```bash
cp .env.example .env
```
编辑 `.env` 补充必填密钥：
- `JWT_SECRET`：Token 签名密钥（不少于 32 字符的随机字符串）。
- `SPRING_ELASTICSEARCH_PASSWORD`：Elasticsearch 访问密码。

### 2. 启动服务
```bash
docker compose up -d
```

### 3. 验证与首次注册
- **健康检查**：访问 `http://<host>:8085/actuator/health`，响应 `{"status":"UP"}` 即表示应用与 ES 均已就绪。
- **管理员注册**：浏览器访问 `http://<host>:8085`。系统**无预置账号**，首个注册用户须使用用户名 `admin`（需与 `.env` 中 `ADMIN_USERS` 一致），系统会自动为其赋予超级管理员权限。

---

## 核心配置与注意点

1. **ES 密码生效机制（首次建卷固化）**
   - ES 密码仅在首次初始化 `es_data` 数据卷时生效。
   - 若后续在 `.env` 中修改了 `SPRING_ELASTICSEARCH_PASSWORD`，需销毁并重建 ES 数据卷：
     ```bash
     docker compose down
     docker volume rm dati_es_data
     docker compose up -d
     ```
     （语义索引可通过系统内元数据重新同步生成，存储在 H2/MySQL 中的业务配置不受影响）。

2. **外接数据库配置**
   - 默认使用内置 H2 数据库（持久化于 `dati_data` 卷）。
   - 若连接外部 MySQL / RDS，在 `.env` 中配置：
     ```env
     SPRING_DATASOURCE_URL=jdbc:mysql://<host>:3306/dati?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai
     SPRING_DATASOURCE_USERNAME=root
     SPRING_DATASOURCE_PASSWORD=your_password
     ```
     启动时将自动维护表结构（`ddl-auto=update`）。若使用云数据库，须将宿主机出口 IP 加入数据库白名单。

3. **公网访问控制**
   - 系统注册接口（`/v1/auth/register`）面向客户端开放。若部署于公网且需限制注册，应在反向代理或防火墙层面限制来源 IP。

---

## 可选：OIDC 单点登录

OIDC 默认关闭，不影响密码登录、游客登录和 API Key。启用时，在身份提供方创建服务端 OIDC 客户端，开放 Authorization Code、PKCE（S256）及 `openid profile`，并登记与 DatI 配置完全一致的回调 URL。身份提供方的 OIDC Discovery 元数据须包含授权、Token、UserInfo 和 JWKS 端点，并支持 `client_secret_basic` 或 `client_secret_post`。

在 Docker Compose 的 `.env` 中填写以下配置。直接运行后端时，把同样的变量注入后端进程。`OIDC_CLIENT_SECRET` 由部署环境注入，不加入前端配置或版本库。

```dotenv
OIDC_ENABLED=true
OIDC_CLIENT_ID=your_client_id
OIDC_CLIENT_SECRET=your_client_secret
OIDC_ISSUER_URI=https://id.example.com
OIDC_REDIRECT_URI=https://dati.example.com/auth/oidc/callback
OIDC_DISPLAY_NAME=OIDC
```

- `OIDC_ISSUER_URI` 填写 Discovery 元数据中的 `issuer` 原值，不要填写 Discovery 文档或授权端点的完整路径。
- `OIDC_EXTEND_PARAMS` 可选，接收键和值均为字符串的 JSON 对象。默认不追加任何授权参数。只有在使用 Casdoor 且希望默认走钉钉登录时，才设置 `OIDC_EXTEND_PARAMS='{"provider_hint":"dingtalk"}'`。其他身份提供方可填写各自支持的扩展参数，例如 `{"prompt":"select_account"}`。这些参数会出现在浏览器的授权 URL 中，不要填写密钥或令牌。`state`、`nonce`、回调地址和 PKCE 等协议参数由 Spring Security 管理，不能覆盖。
- 登录页会显示 OIDC 按钮，也可以直接访问 `/auth/oidc/login`。控制台、回调和登录交换接口须经同一浏览器源访问。反向代理须将 `/auth/` 和 `/v1/` 转发给 DatI 后端。生产使用 HTTPS。若由可信代理终止 TLS，代理应覆盖客户端传入的转发头并设置 `X-Forwarded-Proto: https`，同时配置 `SERVER_FORWARD_HEADERS_STRATEGY=native`，让会话 Cookie 在 HTTPS 下带上 `Secure`。回调访问日志不要记录查询参数或认证头。
- 使用 Vite 本地调试时，将回调地址配置为控制台地址，例如 `http://localhost:5173/auth/oidc/callback`。Vite 会将回调转发到后端。多副本部署须在登录发起、回调和一次性交换期间保持会话粘滞或共享。
- DatI 以 `issuer` 和 `sub` 共同标识外部用户。首次登录自动建普通账号，后续登录复用同一账号，不按邮箱或用户名关联已有账号。浏览器只接收 DatI 自己签发的 JWT，身份提供方的 Token 不交给浏览器。
- 增加其他身份提供方时，在服务端 Spring 配置的 `auth.oidc.providers.<id>` 下增加一组 `client-id`、`client-secret`、`issuer-uri`、`redirect-uri`、`display-name` 和可选的 `oidc-extend-params`（JSON 字符串）。每个 `<id>` 对应 `/auth/<id>/login` 和 `/auth/<id>/callback`。凭据仍通过服务端环境变量注入。

---

## Kubernetes Helm 安装

Chart 位于 `helm/dati`，默认拉取 `ghcr.io/yimindev/dati:latest` 并调度到 `linux/amd64` 节点。可通过 `image.repository` 和 `image.tag` 指定其他镜像。DatI 应用容器默认上限为 **2 核 / 4 GiB**，内置 Elasticsearch 另有 **1 核 / 1 GiB** 上限。两项服务都仅暴露 ClusterIP。DatI 默认连接外部 MySQL，不创建数据库 PVC。内置 Elasticsearch 独立管理其 10 GiB 的索引 PVC，卸载 Chart 时保留。

### 1. 准备同命名空间的 Secret

如果还没有 `dati` 命名空间，先运行 `kubectl create namespace dati`。使用 Secret 管理工具创建 `dati-config`，或者从版本库外的本地环境文件创建：

```bash
kubectl -n dati create secret generic dati-config --from-env-file=/path/to/.env.example
```

必填键是 `JWT_SECRET`（至少 32 字节）和 `SPRING_ELASTICSEARCH_PASSWORD`。启用 OIDC 时还须包含 `OIDC_CLIENT_SECRET`。使用外部数据库时须包含 `SPRING_DATASOURCE_PASSWORD`，无密码则将该键设为空。升级时复用原 `JWT_SECRET`。已有 Elasticsearch 数据卷中的密码不会随 Secret 自动重置。

若使用私有仓库镜像，请在同一命名空间创建镜像拉取 Secret，并传入 `--set-string 'imagePullSecrets[0].name=qingx-registry'`，其中 `qingx-registry` 换成实际名称。也可以由 Chart 用 `secrets.*` 创建应用 Secret，但此方式会将明文 values 保存在 Helm 发布记录中。

### 2. 安装或升级

先创建 MySQL 的 `dati` 数据库并准备应用账号，再从仓库根目录执行。将命令中的 MySQL 地址和用户名换成实际值，也可将这两项改用 [MySQL values 示例](../helm/dati/examples/mysql.yaml) 配置：

```bash
helm upgrade --install dati ./helm/dati \
  --namespace dati --create-namespace \
  --set-string existingSecret=dati-config \
  --set-string 'database.url=jdbc:mysql://mysql.example.com:3306/dati' \
  --set-string 'database.username=dati' \
  --wait --timeout 10m
```

默认 `database.h2.enabled=false` 且 `database.url` 必填。若明确要使用内置 H2，把 MySQL 两项换成 `--set database.h2.enabled=true`。只有此时才使用 `persistence` 配置创建 10 GiB 的数据库 PVC，或挂载 `persistence.existingClaim` 指定的已有卷。H2 模式忽略外部 MySQL 配置。升级切换数据库模式不会迁移数据，Chart 创建的 H2 PVC 会保留。

如果集群没有默认 StorageClass，给实际启用的内置组件设置类名。H2 使用 `persistence.storageClassName`，内置 Elasticsearch 使用 `elasticsearch.persistence.storageClassName`。也可以分别使用对应的 `existingClaim` 挂载已有 PVC。外部 MySQL 和外部 Elasticsearch 同时启用时，Chart 不创建任何 PVC。

Elasticsearch 默认随 Chart 安装（`elasticsearch.enabled=true`）。使用外部实例时，复制 [外部 Elasticsearch 示例](../helm/dati/examples/external-elasticsearch.yaml)，将 `elasticsearch.enabled` 设为 `false`，填写外部 `url`、`username`，并在 `dati-config` 中设置对应的 `SPRING_ELASTICSEARCH_PASSWORD`。为上面的安装命令追加 `-f /path/to/external-elasticsearch.yaml`。此模式不创建 Elasticsearch 的 Deployment、Service 或 PVC，不影响 H2。外部实例默认使用 `standard` 分词器，装有 IK 插件时可覆盖 `elasticsearch.indexAnalyzer` 和 `elasticsearch.searchAnalyzer`。用于启动探测的账号须能访问 `/_cluster/health`，且 DatI 仍需语义索引的读、写和建索引权限。

默认不创建入口。可执行 `kubectl -n dati port-forward svc/dati 8085:8085` 访问控制台。使用 APISIX 和 OIDC 时，复制 [OIDC/APISIX 示例](../helm/dati/examples/oidc-apisix.yaml)，替换登录域名、Issuer、客户端 ID、精确回调地址和 Secret 名，再为上述命令追加 `-f /path/to/oidc-apisix.yaml`。APISIX 和 TLS 证书由集群管理，Chart 不创建证书。更新已有 Secret 后，重启消费该 Secret 的 Deployment 使环境变量生效。

Helm 用 `config.oidc.oidc_extend_params` 配置授权扩展参数，默认为空对象。例如，Casdoor 需要通过钉钉登录时添加以下配置：

```yaml
config:
  oidc:
    oidc_extend_params:
      provider_hint: dingtalk
```

```bash
kubectl -n dati get pods,svc,pvc
kubectl -n dati rollout status deployment/dati --timeout=5m
```

---

## 常用运维命令

| 操作 | 命令 | 说明 |
|------|------|------|
| 更新升级 | `git pull && docker compose pull && docker compose up -d` | 拉取最新镜像并重启，已有数据卷保留 |
| 查看应用日志 | `docker compose logs -f dati-app` | 查看业务与接口调用日志 |
| 查看 ES 日志 | `docker compose logs -f elasticsearch` | 查看 ES 运行与索引日志 |
| 重启服务 | `docker compose restart` | 容器重启，数据保持不变 |
| 彻底重置 | `docker compose down -v` | 销毁容器与数据卷（清空全部数据，慎用） |

---

## 常见排障

| 现象 | 处理方式 |
|------|----------|
| 启动报 `must be set in .env` | 检查 `.env` 文件是否存在，且 `JWT_SECRET`、`SPRING_ELASTICSEARCH_PASSWORD` 均已填入有效值。 |
| 应用日志报 ES 401 | 检查是否曾改动过 ES 密码；若在已有卷上改过密码，需按前文说明重建 `dati_es_data` 卷。 |
| `/actuator/health` 报 DOWN | 执行 `docker compose logs dati-app` 查看具体是 `db` 还是 `elasticsearch` 组件连接异常。 |
| 容器发生 OOM 异常退出 | 宿主机可用内存须保持 2.5GB 以上；低配主机建议配置 1~2GB Swap 交换空间。 |
