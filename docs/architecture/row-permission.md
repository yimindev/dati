# 行级权限设计（Row-Level Permission）

> 状态：V1 设计稿（已定稿实施决策，见 §0）
> 定位：**只做行隔离，不做平台级多租户**
> 关联：[permission.md](permission.md)（资源 ACL）、[mcp-service-management.md](mcp-service-management.md)（MCP 工具执行）、[authentication.md](authentication.md)（身份）

## 0. 实施决策

以下决策优先于正文中与之冲突的描述。

### 0.1 模块与依赖

| 组件 | 位置 | 允许依赖 |
|---|---|---|
| 属性 / 策略 / 校验 / 渲染 / `PrincipalContext` | `com.dati.permission` | 不依赖 `com.dati.mcp`、不依赖 JSqlParser |
| `RowPolicyEnforcer` | `com.dati.mcp.domain.service` | permission、db |
| `SqlRewriteEngine` 及其实现 | `com.dati.db.rewrite` | 第三方解析器 |

第三方解析器类型不得出现在 `permission` / `mcp` 的公开签名中；由架构测试守护。

### 0.2 返回给调用方的 SQL

- 工具返回的 `executed_sql` 是**真正执行的 SQL**，包含注入后的谓词和渲染后的属性值。
- 调用方据此感知行过滤的存在；这是有意的可见性设计。
- 错误消息仍不包含谓词或属性值（与 §7.8 一致）。

### 0.3 语句边界（fail closed）

引用受保护表时，以下语句一律 `ROW_POLICY_ENFORCEMENT_FAILED`，不执行：

- `FOR UPDATE` / `FOR SHARE` / `LOCK IN SHARE MODE` 等锁子句（派生表会改变或破坏锁语义）；
- `EXPLAIN` / `EXPLAIN ANALYZE` / `DESCRIBE`；
- `SELECT ... INTO` / `INTO OUTFILE` / `INTO DUMPFILE`；
- 数据修改 CTE（`WITH x AS (INSERT/UPDATE/DELETE ...)`）。

多语句：整批必须全部可被解析器解析；若整批涉及受保护表且包含无法解析的 `BEGIN` / `START TRANSACTION`，整批拒绝。改写以语句为单位，保持原顺序。

### 0.4 Schema、大小写与方言

- 有效 Schema = SQL 中的显式 schema，否则数据源 `defaultSchema`；两者皆空 → 拒绝。
- 表匹配与现有 `TableService.addTables` 一致：`(schema, name)` 大小写不敏感。策略存 `table_info` 的规范名，唯一索引仅作兜底。
- 允许创建策略的方言：MySQL、MariaDB、PostgreSQL（H2 仅测试）；Doris、ClickHouse 拒绝保存并在运行时 fail closed。

### 0.5 谓词编辑

- 谓词文本是唯一事实来源；前端表单模式只做**正向生成**，不反解析既有表达式。
- 预览响应提供 `form_representable`：AST 顶层不含 `OR` / `NOT` / 嵌套括号时为 true，前端据此决定是否允许切换表单模式。

### 0.6 字面量转义

渲染器不得拼接未校验的字符串：

| 类型 | 规则 |
|---|---|
| 字符串 | 拒绝控制字符；MySQL/MariaDB：`\` → `\\` 且 `'` → `''`；PostgreSQL：`'` → `''` |
| 数字 | `BigDecimal.toPlainString()`，禁止科学计数法、NaN、Infinity |
| 布尔 | `TRUE` / `FALSE` |
| 缺失 | `NULL` |

### 0.7 引擎选择

V1 使用 JSqlParser 5.1（项目已有依赖）。Calcite 未采用：其解析器不接受大量 MySQL / PostgreSQL 方言（`::`、`DISTINCT ON`、`LIMIT start,count`、`ON DUPLICATE KEY UPDATE`、`RETURNING`、jsonb 运算符、优化器 hint 等），且 `SqlWriter` 会重写未被改动的 SQL。

## 1. 背景与定位

DatI 已有两层访问控制：

| 层 | 回答的问题 | 实现 |
|---|---|---|
| 资源 ACL | 能不能访问这个数据源 / 主题 / MCP 服务 | `PermissionService` + `resource_acl` |
| 工具 SQL 策略 | 这个工具允许哪些 SQL 操作（SELECT / INSERT / DDL…） | `SqlPolicy` |
| **行级权限（本设计）** | 同一张表里，调用者能看到哪些行 | 行策略 + SQL 注入 |

核心一句话：

> **策略 = 表 + 谓词；谓词只引用系统变量和管理员定义的属性；读路径注入，写路径拒绝。**

改写引擎通过 §7.10 的 SPI 隔离，后续可整体替换。

### 1.1 与传统租户的区别

本设计不引入租户对象，也不承诺租户级隔离。

| | 传统租户隔离 | 行级数据分区（本设计） |
|---|---|---|
| 隔离对象 | 数据 + 配置 + 身份 + 管理员 + 配额 | 只隔离行 |
| 实现方式 | 独立库 / Schema / 部署 | 共享表 + 分区列 + 行策略 |
| 适用 | SaaS 多租户、强合规 | 一套系统服务多个组织/业务域 |

“租户/组织”在这里就是管理员定义的一个普通用户属性（例如 `org`），不是系统实体。

### 1.2 设计原则

1. **简单优先**：不做预置业务属性、不做多策略叠加、不做服务级覆盖。
2. **默认拒绝**：无法安全注入、无法解析、无法判断 → 拒绝执行。
3. **策略与身份解耦**：策略只引用逻辑属性 key，不引用用户 ID、不引用外部 claim 名。
4. **安全配置独立**：行策略不进 MCP 服务发布快照；服务回滚不会回滚安全策略。
5. **不改变现有语义**：资源 ACL、`SqlPolicy`、数据范围校验保持原样，行策略叠加生效。
6. **不留静默绕过**：LLM / 工具参数不能提供过滤条件；写操作不能绕过只读限制。

## 2. 目标与非目标

### 2.1 V1 目标

- 全局管理员定义用户属性（标量：字符串 / 数字 / 布尔），并给用户维护属性值。
- 数据源 EDIT 用户为已导入表配置一条行策略（全局生效）。
- `execute_sql` 与参数化 SQL 的 SELECT 自动注入谓词；JOIN / 子查询 / CTE / UNION / 别名均覆盖。
- 受保护表在 MCP 通道只读；任何非 SELECT 引用受保护表直接拒绝。
- 受保护表的样例值在 MCP 元数据工具和控制台列值页按规则隐藏。
- 提供策略列表（含未纳管策略）、编辑、启停、删除、渲染预览。
- 属性定义/值变更、策略变更入库审计。
- 管理员可绕过读过滤；owner 不绕过。
- 元数据样例值对管理员同样隐藏（MCP 通道无管理员例外）；控制台按数据源 ACL 判定。

### 2.2 非目标

- 平台级租户对象、租户成员、active tenant 上下文。
- 外部身份源（JWT claims、token exchange、属性发现）、`_claims.*` 直引。
- CSV / 批量导入 / 自服务属性维护。
- 多值属性 / 标签 UI（模型预留，不做）。
- 一表多策略、服务级覆盖、策略集、策略优先级。
- 写操作的 `WITH CHECK` 行级校验。
- 受保护表的受控写（自定义参数化工具）——V1 一律只读，见 §13.3。
- 列级脱敏。
- 策略审批流、版本回滚、审计查询页。
- 数据库原生 RLS。
- 视图 / 存储过程 / 函数内部读取的自动覆盖。
- SCHEMA_SCOPE 下未导入物理表的保护。
- 严格模式（未配置策略的表默认拒绝）。
- 跨租户的元数据 / 配置隔离。
- 批量把策略应用到多张表。

## 3. 核心模型

```
身份/上下文
  ├─ _user.id / _user.name / _user.display_name   （内置身份）
  ├─ _attr.<key>                                   （管理员定义的属性）
  └─ _now / _date                                  （系统时间）

行策略（一张表一条）
  predicate: tenant_id = _attr.org
             AND (dept_id = _attr.dept OR _attr.can_view_all = true)
```

### 3.1 可用变量

| 变量 | 含义 | 来源 |
|---|---|---|
| `_user.id` | 当前用户 UUID | `RequestContext` |
| `_user.name` | 登录名 | `RequestContext` |
| `_user.display_name` | 显示名 | `RequestContext` |
| `_attr.<key>` | 管理员定义的属性 | `user_attribute_value` |
| `_now` | 当前时间 `yyyy-MM-dd HH:mm:ss` | `SystemVariableResolver` |
| `_date` | 当前日期 `yyyy-MM-dd` | `SystemVariableResolver` |

- 没有 `_ctx.tenant`，没有 `_user.groups`。
- 组继续只服务资源 ACL，不进入行策略。

### 3.2 策略示例

```
表：sales.orders
谓词：tenant_id = _attr.org
```

```
表：sales.orders
谓词：
  tenant_id = _attr.org
  AND (dept_id = _attr.dept OR _attr.can_view_all = true)
```

### 3.3 与现有模块的关系

| 模块 | 职责 | 与行策略的关系 |
|---|---|---|
| `permission` | 资源 ACL、管理员判定 | 行策略复用 `PermissionService` 做管理权限判断 |
| `auth` | 用户身份 | 提供 `_user.*`；不提供行策略属性 |
| `datasource` | 表/列元数据 | 策略目标必须是已导入表；列校验依赖 `column_info` |
| `mcp` | 工具执行、数据范围 | 在执行器中调用行策略注入 |
| `db` | SQL 解析、JDBC | JSqlParser 分析与改写 |

## 4. 数据模型

所有表继承 `BasePO`（审计字段），枚举使用 `AttributeConverter`，与现有 PO 风格一致。开发/生产均使用 JPA `ddl-auto=update`，无需单独迁移脚本。

### 4.1 `user_attribute_def` — 属性定义

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | varchar(36) PK | UUID |
| `attribute_key` | varchar(64) unique not null | 稳定标识，`^[a-z][a-z0-9_]{0,63}$` |
| `display_name` | varchar(64) not null | 显示名 |
| `attribute_type` | varchar(16) not null | `STRING` / `NUMBER` / `BOOLEAN`（V1）；`STRING_LIST`（枚举预留，不开放） |
| `description` | varchar(1024) | 可选 |
| `created_by` / `created_at` | | 继承 BasePO |
| `updated_by` / `updated_at` | | 继承 BasePO |

规则：

- `attribute_key` 创建后不可变。
- `attribute_type` 创建后不可变。
- `display_name` / `description` 可编辑。
- 被行策略引用时不能删除。
- 删除时级联删除属性值；审计保留。

### 4.2 `user_attribute_value` — 用户属性值

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | varchar(36) PK | UUID |
| `user_id` | varchar(36) not null | 用户 UUID |
| `attribute_id` | varchar(36) not null | 属性定义 id |
| `value_text` | varchar(1024) | 统一按字符串存储，按定义类型解析 |
| `created_by` / `created_at` | | |
| `updated_by` / `updated_at` | | |

约束：

- unique `(user_id, attribute_id)`。
- 没有行 = 未设置。
- 空字符串 / null 输入 = 删除该行。
- 字符串 trim 后存储。
- 数字按 `BigDecimal` 校验，存规范化字符串。
- 布尔存 `"true"` / `"false"`。
- 不设默认值。

### 4.3 `row_policy` — 行策略

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | varchar(36) PK | UUID |
| `data_source_id` | varchar(36) not null | 数据源 id |
| `schema_name` | varchar(128) not null | 有效 Schema（创建时从 table_info 解析） |
| `table_name` | varchar(128) not null | 表名 |
| `predicate` | varchar(4000) not null | SQL 布尔表达式 |
| `enabled` | boolean not null default true | 启停 |
| `description` | varchar(1024) | 可选 |
| `created_by` / `created_at` | | |
| `updated_by` / `updated_at` | | |

约束：

- unique `(data_source_id, schema_name, table_name)`：一表一策略。
- 策略按名字存，不依赖 `table_info.id`；表被删除/改名后策略保留，标记为“未纳管”。
- 删除数据源时级联删除该数据源所有策略。

### 4.4 `row_policy_attribute_ref` — 策略引用属性

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | varchar(36) PK | UUID |
| `policy_id` | varchar(36) not null | 策略 id |
| `attribute_id` | varchar(36) not null | 属性定义 id |

约束：

- unique `(policy_id, attribute_id)`。
- index `attribute_id`。
- 策略保存时全量替换引用。
- 用于属性使用次数、删除前影响面检查。

### 4.5 `row_permission_audit_log` — 审计

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | varchar(36) PK | UUID |
| `target_type` | varchar(32) | `ATTRIBUTE_DEF` / `ATTRIBUTE_VALUE` / `ROW_POLICY` |
| `target_id` | varchar(36) | 目标 id |
| `target_key` | varchar(128) | 属性 key / 表名，便于查询 |
| `action` | varchar(16) | `CREATE` / `UPDATE` / `DELETE` / `ENABLE` / `DISABLE` |
| `old_value` | text | JSON，可为空 |
| `new_value` | text | JSON，可为空 |
| `operator_id` | varchar(36) | 操作人 UUID |
| `operator_name` | varchar(64) | 操作人登录名 |
| `created_at` | timestamp | 记录时间 |

- 只追加，不更新/删除。
- V1 只入库，不提供查询 API / 页面。

### 4.6 索引

- `user_attribute_def(attribute_key)` unique。
- `user_attribute_value(user_id, attribute_id)` unique；`attribute_id` 普通索引。
- `row_policy(data_source_id, schema_name, table_name)` unique；`data_source_id` 普通索引。
- `row_policy_attribute_ref(policy_id, attribute_id)` unique；`attribute_id` 普通索引。
- `row_permission_audit_log(target_type, target_id)`；`created_at`。

## 5. 属性设计

### 5.1 属性定义

- 全局管理员维护。
- 不提供预置业务属性；租户/组织就是普通属性（如 `org`）。
- key 只允许小写字母、数字、下划线，且以字母开头；不能以 `_` 开头。
- 类型创建后不可变；需要不同类型时新建属性并迁移值。

### 5.2 类型

| 类型 | 用途 | 值规则 |
|---|---|---|
| `STRING` | 组织/租户编码、部门编码、区域 | trim；空 = 未设置；大小写跟随数据库 |
| `NUMBER` | 数字 ID、等级、阈值 | `BigDecimal` 校验；非法 = 未设置 + 告警 |
| `BOOLEAN` | 开关型标记 | 三态：未设置 / true / false |

- V1 不做日期类型的用户属性；需要日期时用字符串属性，并确认目标列类型。`_now` / `_date` 是系统变量，与日期/时间列比较时依赖数据库隐式转换。
- V1 不做枚举/允许值；用户编辑时用已有值自动补全。
- V1 不做多值属性；`STRING_LIST` 只在枚举中预留，V1 不开放定义、不开放策略语法，后续再加。

### 5.3 属性值

- 只有全局管理员能编辑；用户不能自改。
- 单用户编辑，不做 CSV / 批量导入。
- 值变更写审计（会直接改变数据可见范围）；定义/值变更与审计在同一事务内。
- 缺失（没有行）= NULL。
- 不设默认值。

### 5.4 缺失与类型不匹配

运行时统一按 NULL 处理，不回退全量：

- 属性缺失 / 空值 → `NULL`。
- 数字解析失败 → `NULL` + WARN。
- 布尔未设置 → `NULL`。
- 属性值无法解析为声明类型 → `NULL` + WARN。
- 属性类型与列类型不匹配 → 保存时警告；运行时按属性类型生成字面量，由数据库比较。

SQL 三值逻辑保证 `NULL` 不会让行通过；缺失属性通常得到空集，而不是报错。原因是策略里可能有 `OR` 分支，整条拒绝会误伤其他条件。

### 5.5 覆盖率

- 用户属性编辑页显示每个属性的“未设置”状态。
- 用户列表支持按“未设置某属性”筛选。
- 策略预览展示引用属性的当前值/未设置状态，并给出警告。

## 6. 策略设计

### 6.1 字段与范围

| 项 | 规则 |
|---|---|
| 目标 | 数据源 + Schema + 表名；必须是已导入表 |
| 数量 | 一张表一条策略 |
| 生效范围 | 全局；同一张表被多个 MCP 服务暴露时共用 |
| 方向 | V1 只读；写操作一律拒绝 |
| 生效时机 | 保存即时生效；不随服务发布/回滚 |
| 停用 | `enabled=false` 时不过滤 |

### 6.2 谓词语法

```
expr        := orExpr
orExpr      := andExpr ( OR andExpr )*
andExpr     := notExpr ( AND notExpr )*
notExpr     := [ NOT ] primary
primary     := '(' expr ')'
             | operand compareOp operand
             | operand [ NOT ] IN '(' literal (',' literal)* ')'
             | operand [ NOT ] LIKE operand
             | operand [ NOT ] BETWEEN operand AND operand
             | operand IS [ NOT ] NULL

operand     := column | literal | variable
column      := 当前表的列名（不带表前缀）
literal     := 字符串 | 数字 | 布尔 | NULL
variable    := '_user.id' | '_user.name' | '_user.display_name'
             | '_attr.' key | '_now' | '_date'
compareOp   := '=' | '<>' | '>' | '>=' | '<' | '<='
```

允许：

- `AND` / `OR` / `NOT` / 括号。
- 列与常量、列与变量、变量与常量之间的比较。
- `IN` 列表只允许字面量；V1 不支持列表属性。
- `LIKE` / `NOT LIKE`、`BETWEEN`、`IS NULL` / `IS NOT NULL`。
- `IS NULL` / `IS NOT NULL` 只允许作用于表列，不允许作用于变量（避免 `_attr.x IS NULL OR ...` 意外放行）。

不允许：

- 子查询、其他表、JOIN。
- 聚合函数、窗口函数、标量函数（V1 从简）。
- `CASE`、`CAST`、算术表达式。
- 多语句、分号。
- 带表前缀的列（如 `o.id`）；策略只针对单表，列名必须无前缀。

示例：

```sql
tenant_id = _attr.org
```

```sql
tenant_id = _attr.org
AND (dept_id = _attr.dept OR _attr.can_view_all = true)
```

```sql
status = 'published' AND created_at >= _date
```

### 6.3 校验

保存时校验：

1. 谓词可被 JSqlParser 解析为条件表达式。
2. 只包含允许的 AST 节点。
3. 列存在：通过 `column_info` 校验。
4. 变量合法：
   - `_user.*` 只允许 `id` / `name` / `display_name`。
   - `_attr.<key>` 必须在 `user_attribute_def` 中存在。
   - `_now` / `_date` 固定允许。
   - `IS NULL` / `IS NOT NULL` 不能作用于变量。
5. 目标表存在且已导入；Schema 从 `table_info` 解析。
6. 谓词长度 ≤ 4000。
7. 纯常量策略（如 `1=1`）允许，但给出警告。
8. 数据源方言必须是 MySQL、MariaDB、PostgreSQL（H2 仅测试）；Doris、ClickHouse 等其他方言禁止保存策略。

警告（不阻断）：

- 属性类型与列类型不匹配。
- 策略是常量恒真（如 `1=1`），实际不过滤。
- 当前用户缺少引用属性（仅预览时提示）。

### 6.4 生命周期

- 创建 / 更新：按 `(data_source_id, schema_name, table_name)` upsert；策略、引用、审计在同一事务内。
- 启停：`enabled` 开关；运行时只加载 `enabled=true` 的策略，与是否纳管无关。
- 删除：手动删除并审计。
- 表被删除 / 改名：策略保留，状态变为“未纳管”；不自动删除。删除表元数据时前端提示“行策略会保留并标记为未纳管”。
- 同名表重新导入：状态自动恢复“正常”，无需重新关联。
- 表改名：V1 处理方式为删除旧策略 + 在新表上新建；不做“重新关联”入口。
- 删除数据源：级联删除策略与引用；审计保留。

### 6.5 未纳管（孤儿）策略

- 数据源详情新增“行权限”列表，列出该数据源全部策略。
- 状态：
  - `NORMAL`：存在匹配的 `table_info`。
  - `UNMANAGED`：不存在匹配的 `table_info`（表被删除 / 改名 / 未导入）。
- 未纳管策略仍按名字参与运行时匹配；这是有意的 fail-safe，避免同名新表裸奔。
- 未纳管策略在 V1 只能查看/启停/删除，不能编辑谓词（没有列元数据可校验）。
- 表重新导入后可编辑。
- 不做自动清理；需要时手动删除。

### 6.6 权限

| 操作 | 权限 |
|---|---|
| 查看策略列表 | 数据源 `VIEW` |
| 创建 / 更新 / 删除 / 预览 | 数据源 `EDIT` |
| 管理员 | 全部 |

### 6.7 预览

V1 只做**渲染预览**，不查询数据源：

- 使用当前登录用户的属性值。
- 展示渲染后的谓词（展示 SQL，不执行）。
- 展示每个引用属性的当前值 / 未设置状态。
- 展示缺失属性、类型不匹配等警告。
- 支持复制 SQL，人工到数据库验证。
- 不选用户、不显示行数、不返回样例数据。
- 预览始终按普通主体渲染，不应用管理员绕过。

实际数据效果用现有“工具测试”验证：工具测试按当前用户执行，行策略同时生效。

### 6.8 影响面

- `row_policy_attribute_ref` 支持：
  - 某属性被多少策略引用。
  - 删除属性前的影响面检查。
- 数据源策略列表展示每张受保护表。
- MCP 服务数据范围页展示“受保护表”标记与数量。
- 表被多个服务暴露时，修改策略影响所有服务。

## 7. 运行时执行设计

### 7.1 组件

| 组件 | 位置 | 职责 |
|---|---|---|
| `UserAttributeService` | `permission/domain/service` | 属性定义 CRUD、用户属性值读写、解析 |
| `RowPolicyService` | `permission/domain/service` | 策略 CRUD、启用策略解析、样例隐藏判定、引用维护、孤儿状态 |
| `PolicyPredicateEngine` | `permission/domain/service` | 谓词校验/渲染 SPI；接口不暴露解析器类型 |
| `JsqlParserPolicyPredicateEngine` | `db/rewrite/jsqlparser` | 基于 JSqlParser 的谓词校验、渲染实现 |
| `RowPolicyEnforcer` | `mcp/domain/service` | 执行入口：判定读/写、管理员绕过、调用改写器 |
| `SqlRewriteEngine` / `JsqlParserRewriteEngine` | `db/rewrite` | 纯 SQL AST 改写：把受保护表替换为过滤后的派生表 |
| `PrincipalContext` | `permission/domain/model` | `userId`、`name`、`displayName`、属性 map、是否管理员 |

调用链：

```
ToolExecutor
  ├─ SqlAnalyzer.analyze(sql)
  ├─ SqlPolicy.validate(...)
  ├─ ScopeValidator.validate(...)
  └─ RowPolicyEnforcer.enforce(sql, analysis, dsId, defaultSchema, dbType, placeholders)
        ├─ 解析 principal
        ├─ 按表加载启用策略
        ├─ 写语句 → 拒绝
        ├─ 读语句 → RowFilterRewriter → 改写后的 SQL
        └─ 执行
```

### 7.2 Principal 解析

- 从 `RequestContext.getUser()` 取身份；无用户时（理论上 MCP 已认证）按匿名的 NULL 处理。
- 管理员：`PermissionService.isAdmin(user.getName())`。
- 属性值：按 `user_id` 批量读取 `user_attribute_value` + `user_attribute_def`。
- 系统变量：复用 `SystemVariableResolver`（`_now` / `_date`）。
- API Key 认证最终映射到用户，属性按该用户解析。
- Guest 用户不在 `users` 表，属性值视为未设置，按 NULL 处理。
- 每次工具执行解析一次，查询里多张表复用同一份 principal。

### 7.3 SQL 改写

使用项目已有的 JSqlParser 5.1。

#### 基本策略

把每个受保护表引用替换为一个过滤后的派生表：

```sql
-- 原始
SELECT o.id, c.name
FROM sales.orders o
JOIN sales.customers c ON c.id = o.customer_id
WHERE o.status = 'paid'

-- org = 'acme'，orders 受保护，customers 不受保护
SELECT o.id, c.name
FROM (SELECT * FROM sales.orders WHERE tenant_id = 'acme') o
JOIN sales.customers c ON c.id = o.customer_id
WHERE o.status = 'paid'
```

选择派生表而不是把谓词塞进 `WHERE` / `ON`：

- 对 INNER JOIN / LEFT JOIN / RIGHT JOIN / FULL JOIN 都保持原语义。
- 对子查询、CTE、UNION、自连接都适用。
- 不需要判断谓词应该放在 `ON` 还是 `WHERE`。
- 数据库优化器通常会把谓词下推；性能影响通过测试评估。

#### 别名规则

- 原表有别名：派生表沿用原别名。
- 原表无别名：派生表使用表名作为别名。
- 如果查询里出现 `schema.table.column` 形式的列引用，V1 无法安全改写 → fail closed。
- 引号 / 反引号标识符按原样保留。

#### 递归范围

需要递归处理：

- `PlainSelect` 的 `FROM` 与 `JOIN`。
- 子查询（`ParenthesedSelect` / `SubSelect`）。
- CTE（`WITH`）内部的 SELECT。
- `UNION` / `INTERSECT` / `EXCEPT` 的每个分支。
- 同一张表出现多次（自连接）：每个引用各自包裹，各自别名。

#### 变量替换

- 策略谓词中的 `_attr.<key>`、`_user.*`、`_now`、`_date` 替换为 JSqlParser 字面量节点：
  - `StringValue`（字符串）
  - `LongValue` / `DoubleValue`（数字）
  - `BooleanValue`（布尔）
  - `NullValue`（缺失）
- **禁止字符串拼接**；所有值通过 AST 节点构造，避免 SQL 注入。
- 属性值来自管理员维护的数据，不来自 LLM / 工具参数，但仍按不可信输入处理。
- 转义规则见 §0.6。
- `_attr.` / `_user.` 是保留前缀：先识别变量，再判定表限定列。

#### 多语句

- 先用 `SqlAnalyzer` / JSqlParser 分析全部语句。
- 任一句违规 → 整条请求拒绝，不执行任何语句。
- 全部为 SELECT 时，逐句改写后执行。
- 整批涉及受保护表且包含解析器无法处理的 `BEGIN` / `START TRANSACTION` → 整批拒绝。

#### 改写后不变量（强制）

改写结果必须满足，否则整条请求拒绝：

1. 序列化前按对象身份核对：每个受保护表引用都被替换为派生表，残留引用（含被遗漏的嵌套节点）→ 拒绝；
2. 重新解析改写后的 SQL，`?` 占位符数量等于 bindings 数量，且原受保护表仍被引用；
3. 语句数量与顺序不变。

#### 无受保护表时原样透传

改写器未命中任何受保护表时返回原 SQL 字符串，不做重新序列化。

#### 参数化 SQL

- `ParameterizedSqlExecutor` 先渲染模板，得到 SQL + bindings。
- 对渲染后的 SQL 执行同一套改写。
- 改写只插入字面量，不新增 `?`，原有 bindings 顺序保持不变。
- 执行前测试确认 `?` 位置未变；若 JSqlParser 无法保持，fail closed。

#### 与现有 `SqlPolicy` 的顺序

1. `SqlAnalyzer.analyze`：操作类型 + 引用表。
2. `SqlPolicy.validate`：工具允许的操作。
3. `ScopeValidator.validate`：服务数据范围。
4. `RowPolicyEnforcer.enforce`：行过滤 / 写拒绝。
5. 执行。

行策略不替代前两层；它只在已允许的查询上追加数据可见性约束。

### 7.4 写路径

#### 原则

> 受保护表在 MCP 通道是只读的。
> 任何非纯 SELECT 语句，只要引用受保护表（目标或来源），整条请求拒绝。

#### 规则

| 语句 | 引用受保护表 | 行为 |
|---|---|---|
| SELECT（JOIN / 子查询 / CTE / UNION） | 是 | 注入谓词后执行 |
| SELECT 带锁子句（`FOR UPDATE` / `FOR SHARE`） | 是 | 拒绝（见 §0.3） |
| SELECT | 否 | 按现有 `SqlPolicy` 执行 |
| INSERT / UPDATE / DELETE / MERGE | 是（目标或来源） | 拒绝整条请求 |
| INSERT / UPDATE / DELETE / MERGE | 否 | 按现有 `SqlPolicy` 执行 |
| DDL（CREATE / ALTER / DROP / TRUNCATE / RENAME / INDEX…） | 是 | 拒绝 |
| DDL | 否 | 按现有 `SqlPolicy` 执行 |
| SET / USE | 目标数据源存在启用策略 | 拒绝 |
| BEGIN / COMMIT / ROLLBACK | 任意 | 允许 |
| 其他 / 无法解析 | 任意 | 现有 `SqlPolicy` 拒绝；涉及受保护表则 fail closed |

#### 关键绕过路径

- **CTAS / INSERT SELECT / UPDATE 子查询**：非 SELECT 且引用受保护表 → 整条拒绝，防止把数据复制到未保护表再读。
- **`SET search_path` / `USE database`**：可能改变表名解析。目标数据源存在启用策略时，运行时一律拒绝 SET / USE；保存工具配置时不做校验（策略可能在之后创建）。
- **视图 / 存储过程 / 函数**：V1 不分析内部；视图本身可配策略，基表策略不穿透。数据库账号权限是最后一道防线。
- **多语句**：先分析全部语句，任一句违规 → 整条拒绝，避免部分执行。
- **参数化 SQL**：渲染后的 SQL 走同一套规则；V1 对受保护表同样只读，受控写（UPDATE/DELETE）作为 V1.1 待办，见 §13.3；`readOnly` 注解只是提示，不是安全控制。
- **元数据工具**：`update_table_info` / `update_column_info` / `upsert_term` 只写 DatI 元数据，不写业务行，不受行策略限制。

#### 管理员

- 读：绕过行过滤。
- 写：仍然拒绝。管理员需要改数据时走数据库，不走 MCP 工具。
- 绕过行为记 INFO 日志（用户、服务、表）。

#### 数据库账号

- 建议只读服务使用只读数据库账号。
- 平台 SQL 策略是纵深防御，不是唯一防线。

### 7.5 元数据路径

| 通道 | 行为 |
|---|---|
| `search_metadata` | 受保护表的 `sample_values` 置空；表/列描述仍可见 |
| `get_table_info` | 受保护表的 `sample_values` 置空 |
| `list_tables` | 不涉及行数据，不处理 |
| 控制台列值页 `getValues` | 受保护表仅数据源 `EDIT` 用户或管理员可见；其他用户返回空页 |
| 语义索引 | 索引仍保留样例值；只在响应层过滤 |

### 7.6 管理员绕过

- 仅 `auth.admin-users` 配置的全局管理员。
- 资源 owner 不绕过行过滤。
- 管理员绕过只影响读过滤，不影响写拒绝。
- 绕过记录在运行时日志；不入库审计（V1）。

### 7.7 性能与缓存

- V1 不做跨请求策略缓存：每次执行按数据源 + 表名批量加载启用策略，保证策略变更立即生效。
- 属性定义与属性值按请求读取；查询里的多张表复用同一份 principal。
- 谓词解析/渲染在每次执行时完成；策略谓词很短，开销可接受。
- 派生表依赖数据库优化器下推谓词；上线前对典型查询做 `EXPLAIN` 对比。
- 后续如需优化，可加带 TTL 的本地缓存 + 显式失效，但不能牺牲“策略变更立即生效”。

### 7.8 失败模式

以下情况一律 `ROW_POLICY_ENFORCEMENT_FAILED`，不执行查询：

- SQL 无法解析或无法安全改写。
- 表引用的 Schema 无法解析（默认 Schema 为空且 SQL 未显式指定）。
- 策略谓词无法解析 / 渲染。
- 策略引用的属性定义不存在（脏数据）。
- 方言不支持（V1 仅保证 MySQL、MariaDB、PostgreSQL；Doris、ClickHouse 等其他方言 fail closed）。
- 带 `schema.table.column` 形式列引用的受保护表。
- 非 SELECT 语句引用受保护表且无法确定其表引用。
- `SELECT INTO` / 数据修改 CTE 等被判定为写操作的 SELECT。

工具错误：

| 错误 | 类别 | 场景 |
|---|---|---|
| `ROW_POLICY_WRITE_UNSUPPORTED` | `PERMISSION_DENIED` | 写受保护表 |
| `ROW_POLICY_ENFORCEMENT_FAILED` | `PERMISSION_DENIED` | 注入失败 / 无法解析 / 方言不支持 |

错误消息包含表名/语句序号，不包含谓词或属性值。

### 7.9 已知边界

| 边界 | V1 行为 |
|---|---|
| 受保护表的受控写 | V1 一律拒绝；V1.1 评估参数化 SQL 的行范围内 UPDATE/DELETE |
| 视图内部读取基表 | 不覆盖；视图本身可作为策略对象 |
| 存储过程 / 函数内部读取 | 不覆盖；依赖数据库账号权限 |
| SCHEMA_SCOPE 下未导入表 | 不保护；服务数据范围页显示覆盖率提示 |
| 表名 / Schema 大小写 | 按数据源方言和 `table_info` 规范化 |
| 同义词 / 动态 SQL | 不覆盖；动态 SQL 通常被 `SqlPolicy` 拒绝，同义词依赖数据库治理 |
| 临时表 / CTAS 绕过 | 写受保护表被拒绝；空临时表不构成泄露 |
| 无默认 Schema 的数据源 | 无法解析表引用 → fail closed |
| ClickHouse 等其他方言 | fail closed |

### 7.10 引擎 SPI

`db/rewrite` 是唯一接触 SQL 解析器的位置，接口不暴露第三方 AST 类型。谓词校验/渲染与 SQL 改写拆成两个 SPI：

```java
public interface PolicyPredicateEngine {

    Validation validate(String predicateSql, Map<String, String> columnTypes,
                        Map<String, UserAttributeType> attributeTypes);

    String render(String predicateSql, Map<String, UserAttributeState> attributes,
                  Map<String, Object> systemVariables, DbType dbType);

    record Validation(Set<String> attributeKeys, List<String> warnings,
                      boolean formRepresentable) {}
}

public interface SqlRewriteEngine {

    RewriteResult rewrite(String sql, String defaultSchema,
                          Map<TableKey, String> filtersByTable);

    void assertRewritten(String rewrittenSql, String defaultSchema,
                         Set<TableKey> protectedTables, int bindingCount);
}
```

- `PolicyPredicateEngine` 接口在 `permission`，实现 `JsqlParserPolicyPredicateEngine` 在 `db/rewrite/jsqlparser`；`permission` 不依赖 JSqlParser。
- `SqlRewriteEngine` 只负责把受保护表替换为过滤后的派生表，不负责谓词语义。
- `TableKey(schema, name)` 为项目自有类型；数据源在一次改写内固定，不属于引擎输入。
- 无受保护表时返回 `applied=false`，调用方使用原始 SQL，避免无谓的重新序列化。
- `RewriteResult` 携带 `applied` 标记与改写后的 SQL。
- 失败按原因分类：`PARSE_ERROR` / `UNSUPPORTED_NODE` / `AMBIGUOUS_REF` / `RESIDUAL_PROTECTED_TABLE` / `DIALECT_UNSUPPORTED`，记录 WARN 与计数，作为后续是否更换引擎的依据。
- 切换引擎的验收标准：`RowFilterRewriterCorpusTest`（真实查询语料）全部通过。

## 8. 权限与审计

### 8.1 权限

运行 `permissionService.requireAdmin()` 判定全局管理员（`auth.admin-users`）。

| 操作 | 权限 |
|---|---|
| 属性定义 CRUD | 全局管理员 |
| 用户属性值读写 | 全局管理员 |
| 用户列表（属性页） | 全局管理员 |
| 策略列表 | 数据源 `VIEW` |
| 策略创建 / 更新 / 删除 / 预览 | 数据源 `EDIT` |
| 管理员 | 全部 |

新增 `PermissionService.requireAdmin()`，基于 `auth.admin-users`。

### 8.2 审计

| 事件 | old/new |
|---|---|
| 属性定义创建/修改/删除 | 定义字段 |
| 用户属性值修改 | 每个变化的 key 的旧值/新值 |
| 策略创建/修改/删除/启停 | 谓词、enabled、引用属性 |

- 审计入库，V1 不提供查询页面。
- 管理员绕过只记运行时日志。
- 运行时不逐查询写审计，避免高写入放大。

## 9. API 设计

统一前缀 `/v1`，JSON 使用项目现有 snake_case 约定。

### 9.1 属性定义

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/v1/user-attribute-defs` | 管理员 | 列表 + `usage_count` |
| POST | `/v1/user-attribute-defs` | 管理员 | 创建 |
| PUT | `/v1/user-attribute-defs/{id}` | 管理员 | 改显示名/描述 |
| DELETE | `/v1/user-attribute-defs/{id}` | 管理员 | 删除（被引用时 409） |

创建请求：

```json
{
  "key": "org",
  "display_name": "组织",
  "type": "STRING",
  "description": "用户所属组织"
}
```

更新请求只允许：

```json
{
  "display_name": "组织",
  "description": "用户所属组织"
}
```

### 9.2 用户属性值

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/v1/users` | 管理员 | 分页用户列表（属性页用），支持 `keyword` / `missing_attribute` |
| GET | `/v1/users/{userId}/attributes` | 管理员 | 全部定义 + 当前值 |
| PUT | `/v1/users/{userId}/attributes` | 管理员 | 批量设置值；空值清除 |

设置请求：

```json
{
  "values": {
    "org": "acme",
    "level": "3",
    "can_view_all": "false"
  }
}
```

值统一用字符串传输，后端按属性类型解析；`null` / 空字符串表示清除。

### 9.3 行策略

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/v1/data-sources/{dsId}/row-policies` | DS VIEW | 全部策略，含未纳管 |
| PUT | `/v1/data-sources/{dsId}/row-policies` | DS EDIT | 按表 upsert（目标必须是已导入表） |
| PATCH | `/v1/data-sources/{dsId}/row-policies/{policyId}` | DS EDIT | 启停（正常 / 未纳管策略都可用） |
| DELETE | `/v1/data-sources/{dsId}/row-policies/{policyId}` | DS EDIT | 删除（校验策略属于该数据源） |
| POST | `/v1/data-sources/{dsId}/row-policies/preview` | DS EDIT | 渲染预览，不查数据 |

列表响应（V1 直接返回数组）：

```json
[
  {
    "id": "p1",
    "schema": "sales",
    "table": "orders",
    "table_id": "t1",
    "status": "NORMAL",
    "enabled": true,
    "predicate": "tenant_id = _attr.org",
    "referenced_attributes": ["org"],
    "updated_at": "2026-10-01T10:00:00Z"
  }
]
```

`status`：`NORMAL` / `UNMANAGED`。

Upsert 请求：

```json
{
  "schema": "sales",
  "table": "orders",
  "predicate": "tenant_id = _attr.org",
  "enabled": true,
  "description": "按组织隔离"
}
```

Upsert 响应：

```json
{
  "id": "p1",
  "warnings": ["attribute 'org' is STRING but column 'tenant_id' is BIGINT"]
}
```

启停请求：

```json
{
  "enabled": false
}
```

预览请求：

```json
{
  "schema": "sales",
  "table": "orders",
  "predicate": "tenant_id = _attr.org"
}
```

预览响应：

```json
{
  "rendered_predicate": "tenant_id = 'acme'",
  "form_representable": true,
  "attributes": [
    { "key": "org", "display_name": "组织", "type": "STRING", "value": "acme", "set": true }
  ],
  "warnings": []
}
```

- 预览不执行数据源查询。
- 未纳管表不允许 upsert / preview；可查看/启停/删除。
- 硬错误返回 400；警告在响应中返回，不阻断保存。

## 10. 前端设计

### 10.1 页面

| 路由 | 说明 |
|---|---|
| `/settings/attributes` | 属性定义列表 + 新建/编辑/删除；显示使用次数 |
| `/settings/user-attributes` | 用户列表 + 单用户属性编辑；显示未设置状态 |
| `/datasources/[id]/row-policies` | 数据源策略列表（含未纳管）+ 启停/编辑/删除/预览 |

现有数据源表列表增加“行权限”列：未配置 / 已启用 / 已停用，点击跳到策略页或直接打开弹窗。

MCP 服务数据范围页：受保护表显示盾牌标记 + “N 张表受行级保护”汇总；此处只读，链接到数据源策略页。

### 10.2 策略编辑弹窗

- 目标表（只读）。
- 启用开关。
- 两种模式：
  - **表单模式**：条件列表，默认全部 `AND`；支持 `=`、`<>`、`>`、`>=`、`<`、`<=`、`IN`（常量列表）、`LIKE`、`IS NULL`；值来源为常量 / 系统变量 / 用户属性。
  - **表达式模式**：完整谓词文本，支持 `AND/OR/NOT/括号`；变量插入按钮；列名提示。
- 复杂表达式（含 OR）切换到表达式模式编辑。
- 校验按钮 / 保存前校验。
- 预览面板：渲染后谓词、属性值、缺失警告、复制 SQL。
- 删除：`ElMessageBox.confirm`。

### 10.3 属性管理

- 属性定义列表：key、显示名、类型、使用次数、更新时间。
- 新建：key、显示名、类型、描述；key/type 创建后只读。
- 删除：显示“被 N 条策略引用”，被引用时禁用删除。
- 用户属性编辑：按类型生成输入控件：
  - 字符串：输入框 + 已有值自动补全。
  - 数字：数字输入框。
  - 布尔：三态下拉（未设置 / 是 / 否）。
- 表单展示“未设置”状态；不提供 CSV 导入。

### 10.4 设计规范

- 沿用 `DataTableShell`、`el-table`、`el-dialog`、`el-empty`、`el-tag`。
- 颜色使用 `var(--ep-color-*)`，不写裸 hex。
- 所有用户文案走 i18n（`zh.ts` / `en.ts`）。
- 图标使用 Element Plus 图标，不用 emoji。
- 删除操作二次确认；加载态 `v-loading`。

### 10.5 i18n

新增命名空间：

```
rowPolicy.*
attribute.*
```

覆盖列表、表单、校验消息、预览、空状态。

## 11. 错误码

新增到 `ErrorCode`（PM 前缀）：

| 错误码 | HTTP | 说明 |
|---|---|---|
| `PM_ATTRIBUTE_INVALID` | 400 | 属性 key/类型/值非法 |
| `PM_ATTRIBUTE_DUPLICATE` | 409 | 属性 key 已存在 |
| `PM_ATTRIBUTE_NOT_FOUND` | 404 | 属性不存在 |
| `PM_ATTRIBUTE_IN_USE` | 409 | 属性被策略引用，不能删除 |
| `PM_ATTRIBUTE_USER_NOT_FOUND` | 404 | 设置属性值时用户不存在 |
| `PM_ROW_POLICY_INVALID` | 400 | 谓词非法 / 未知列 / 未知属性 / 禁用语法 |
| `PM_ROW_POLICY_TABLE_INVALID` | 400 | 目标不是已导入表 |
| `PM_ROW_POLICY_NOT_FOUND` | 404 | 策略不存在 |
| `PM_ROW_POLICY_UNSUPPORTED_DIALECT` | 400 | 数据源方言不支持行策略 |

PUT 属性定义只接受 `display_name` / `description`，key 与 type 不可提交，因此不引入“不可变”错误码。

工具错误新增到 `ToolError`：

| 错误 | 类别 | 说明 |
|---|---|---|
| `ROW_POLICY_WRITE_UNSUPPORTED` | `PERMISSION_DENIED` | 写受保护表 |
| `ROW_POLICY_ENFORCEMENT_FAILED` | `PERMISSION_DENIED` | 注入失败 / 无法解析 / 方言不支持 |

## 12. 测试

### 12.1 单元测试

- `JsqlParserPolicyPredicateEngineTest`：合法/非法谓词、变量白名单、列校验、禁用语法、字符串/数字/布尔/NULL 渲染、方言语义转义、`form_representable`。
- `JsqlParserRewriteEngineTest`：单表、别名、JOIN、LEFT JOIN、子查询、CTE、UNION、自连接、多语句、schema 限定、引号标识符。
- `RowPolicyServiceTest`：CRUD、upsert、引用维护、未纳管状态、数据源级联删除。
- `RowPolicyRepositoryTest`：唯一约束、大小写不敏感查找、级联删除。
- `RowPolicyEnforcerTest`：读改写、写拒绝、SET/EXPLAIN/FOR UPDATE/SELECT INTO 拒绝、管理员绕过、schema 缺失、占位符保持。
- `UserAttributeServiceTest`：类型解析、空值清除、控制字符拒绝、key/type 不可变、删除被引用阻断。

### 12.2 集成测试（H2）

- 两个用户不同 `org`，同一张表 `execute_sql` 返回不同行（`RowPolicyExecutorIntegrationTest`）。
- JOIN / 子查询 / CTE / UNION 均被过滤。
- 自连接两个别名都被过滤。
- `INSERT/UPDATE/DELETE/DDL` 引用受保护表 → 拒绝，数据未变。
- `INSERT INTO 未保护表 SELECT FROM 受保护表` → 拒绝。
- `SET search_path` → 拒绝。
- 管理员读全量、写拒绝。
- 属性缺失 → 空集，不报错、不回退全量。
- 策略停用 / 无策略 → 行为与改造前一致。
- 参数化 SQL 的 `?` 绑定顺序不变。
- 元数据样例隐藏；控制台列值对 VIEW 用户为空。
- 未纳管策略按名字生效；同名表重新导入恢复。
- 非法策略保存 400。

### 12.3 前端测试

- 策略编辑器：表单生成谓词、变量插入、校验、预览。
- 属性编辑：类型控件、未设置状态、删除保护。
- 列表状态：NORMAL / UNMANAGED 展示。

### 12.4 E2E

新增 `e2e-tests/test-cases/row-permission.md`，覆盖：

1. 管理员创建属性 `org`。
2. 给两个用户设置不同 `org`。
3. 在共享表上创建策略 `tenant_id = _attr.org`。
4. 两个用户通过 MCP `execute_sql` 得到不同行。
5. 参数化工具同样生效。
6. JOIN / CTE / UNION 过滤。
7. 写受保护表被拒绝。
8. 管理员看到全量。
9. 停用策略立即恢复。
10. 删除表后策略变为未纳管；重新导入恢复。
11. 被引用属性不能删除。
12. 非法谓词返回 400。

### 12.5 安全回归

- `UNION`、`OR 1=1`、注释、多语句、CTAS、INSERT SELECT、`SET search_path`、自连接别名、子查询绕过。
- 确认每个表引用都被包裹，而不是只过滤第一个。
- 确认 LEFT JOIN 不因过滤变成 INNER JOIN。
- 确认缺失属性不会返回全量。
- 确认改写失败不会静默执行原 SQL。

## 13. V1 范围与后续

### 13.1 V1 交付清单

- [ ] 数据模型 + PO/DAO/Mapper/Service。
- [ ] 属性定义管理 API + 页面。
- [ ] 用户属性值管理 API + 页面（单用户编辑，无 CSV）。
- [ ] 行策略 CRUD + 列表（含未纳管）+ 预览。
- [ ] `execute_sql` / 参数化 SQL 读路径注入。
- [ ] 写路径拒绝 + `SET`/`USE` 限制。
- [ ] 元数据样例值隐藏 + 控制台列值限制。
- [ ] MCP 服务数据范围受保护标记。
- [ ] 审计入库。
- [ ] 单元 / 集成 / E2E 测试。
- [ ] 文档更新。

### 13.2 后续版本

| 版本 | 能力 |
|---|---|
| V1.1 | 多值属性 / 标签、批量应用策略、重新关联未纳管策略、审计查询页、受保护表的 `ROW_SCOPED_WRITE`（仅参数化 SQL，单表 UPDATE/DELETE） |
| V1.5 | 外部身份源、claim → 属性映射、token exchange |
| V2 | INSERT / UPDATE 的 `WITH CHECK`、列级脱敏 |
| V3 | 外部 PDP、数据库原生 RLS、策略审批流、平台级租户 |

### 13.3 已知限制与待办（V1）

| ID | 限制 | V1 行为 | 影响 / 绕行 | 后续 |
|---|---|---|---|---|
| LIMIT-01 | 受保护表的受控写 | `execute_sql` 与参数化 SQL 对受保护表一律只读；INSERT / UPDATE / DELETE / DDL 全部拒绝 | 自定义工具无法对受保护表做受控更新；需要写入时走未保护 staging 表、数据库存储过程或数据库账号 | V1.1 评估 `ROW_SCOPED_WRITE`：仅参数化 SQL、单表 UPDATE/DELETE、谓词注入 WHERE、禁止修改策略引用列；INSERT 单独设计 |
| LIMIT-02 | INSERT 的 `WITH CHECK` | 受保护表 INSERT 一律拒绝 | 需要插入时走未保护表/存储过程 | V2：`WITH CHECK` 或窄版绑定值校验 |

> 这是 V1 的有意取舍，不是缺陷：缺少 `WITH CHECK` 时允许写，会留下“改分区列 / 插入别人的行”的漏洞。V1 先把读路径闭环，写路径在 V1.1/V2 单独设计。

## 14. 风险与待确认

| 风险 | 说明 | 应对 |
|---|---|---|
| SQL 改写方言覆盖 | JSqlParser 对 MySQL/PostgreSQL 之外方言支持有限 | V1 仅保证 MySQL/PostgreSQL；其他 fail closed |
| 派生表性能 | 包裹表可能影响优化器下推 | 上线前 `EXPLAIN` 对比；必要时改为 WHERE/ON 注入 |
| `schema.table.column` 引用 | 派生表别名可能破坏限定引用 | V1 fail closed |
| 未纳管策略 | 同名新表可能命中旧策略 | 有意 fail-safe；列表可见、可删 |
| 属性覆盖不足 | 管理员遗漏用户属性值 → 空集 | 未设置提示 + 预览警告 |
| 视图 / 存储过程 | 基表策略不穿透 | 文档标注；建议视图本身配策略 |
| 管理员写 | 已确认拒绝 | 管理员改数据走数据库 |
| 审计查询 | V1 无页面 | 后续补 |

## 15. 参考

- 资源 ACL：[permission.md](permission.md)
- 身份认证：[authentication.md](authentication.md)
- MCP 服务管理：[mcp-service-management.md](mcp-service-management.md)
- SQL 模板引擎：[template-engine.md](template-engine.md)
