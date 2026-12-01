# 材料操作审计

新增 `clck.operation_log`，不增加前端页面或日志修改/删除接口。应用启动时按 `src/main/resources/db/operation-log.sql` 执行 `CREATE TABLE IF NOT EXISTS`；也可以在部署前手动执行该脚本。已有业务记录不会被回填成历史日志。

## 覆盖范围

通过 `ShipmentDetailsService` 执行的材料新增、批量导入、编辑、单条/批量删除、入库、出库、转库、返库、退货、结算及单价更新。两个 Excel 上传入口在解析失败、尚未调用材料服务时也会保留失败记录。普通查询、预览和导出不写入本表。

记录账号来自登录拦截器设置的 `userToken`，保存当时的账号、用户 ID 和姓名，不接受请求参数指定操作人。没有 HTTP 请求的服务调用记为 `SYSTEM`；HTTP 请求没有可用身份时记为 `UNKNOWN`，不会冒充已登录账号。IP 使用应用实际连接端地址，不直接信任客户端自行填写的转发头。

此版本聚焦材料模块，未覆盖成品库、用户管理等其他模块。直接使用数据库客户端执行 SQL 不经过应用，仍需依靠数据库 binlog/审计；无法从数据库连接账号反推出应用登录账号。

## 如何读日志

- 每条发生变化的 `shipment_details` 记录对应一条日志。`record_id` 是数据库 ID，`unique_identifier` 是操作后的材料 ID（删除时为删除前 ID）。修改材料 ID 的旧值可在 `before_data` 中查询。
- `operated_at` 为实际执行时间，采用北京时间，独立于用户选择的到货日/出入库日期。
- 同一次请求的批量操作共享 `request_id`，一批删除 3 条可查询到 3 条对应的删除前快照。
- `change_type` 为 `INSERT`、`UPDATE`、`DELETE`、`NO_CHANGE` 或 `FAILED`。`NO_CHANGE` 表示未命中记录或数据没有实际变化；`FAILED` 表示操作失败，不代表修改已生效。
- `before_data`、`after_data` 保存完整材料行 JSON；新增的 before 为 NULL，删除的 after 为 NULL。失败记录不声称保存了已生效的 after 快照。`target_data` 保留目标 ID/材料 ID/筛选条件，便于查询未命中或失败的操作。
- `source_file` 仅保存导入文件名；不保存上传文件内容、Cookie、令牌、密码、验证码或整个 HTTP 请求。

## 事务保证

材料修改及成功日志使用同一个 `clckTransactionManager` 事务。先锁定并读取目标行，再修改、读取结果并写入日志；审计写入失败则业务修改一起回滚，接口返回失败。受检业务异常也会回滚。

失败记录在回滚后另起事务写入，避免被业务事务一起撤销。若数据库本身不可用，失败记录也可能无法入库，此时应用错误日志保留 `requestId`，不会把失败改写为成功。所有记录从部署并启动新版本之后开始生效。

## 常用 SQL

查询今天发生的材料修改/删除：

```sql
SELECT id, operated_at, account, user_name, operation, change_type,
       record_id, unique_identifier, request_id, request_path, client_ip
FROM clck.operation_log
WHERE operated_at >= '2026-11-03 00:00:00'
  AND operated_at <  '2026-11-04 00:00:00'
  AND change_type IN ('UPDATE', 'DELETE')
ORDER BY id;
```

按数据库 ID 查全过程（即使材料已被删除）：

```sql
SELECT * FROM clck.operation_log
WHERE record_id IN (64760, 64761, 64762)
ORDER BY id;
```

按材料 ID 查，包括后来被改掉的旧材料 ID：

```sql
SELECT * FROM clck.operation_log
WHERE unique_identifier = '261103-50'
   OR JSON_UNQUOTE(JSON_EXTRACT(before_data, '$.unique_identifier')) = '261103-50'
ORDER BY id;
```

查某次请求的整批记录：

```sql
SELECT * FROM clck.operation_log
WHERE request_id = '替换为要查的请求编号'
ORDER BY id;
```

查看最近删除的重量和规格：

```sql
SELECT operated_at, account, record_id, unique_identifier,
       JSON_EXTRACT(before_data, '$.weight') AS deleted_weight,
       JSON_UNQUOTE(JSON_EXTRACT(before_data, '$.dimensions')) AS deleted_dimensions
FROM clck.operation_log
WHERE change_type = 'DELETE'
ORDER BY id DESC
LIMIT 100;
```

查看失败操作，包括批量操作的目标 ID：

```sql
SELECT operated_at, account, operation, record_id, unique_identifier,
       target_data, source_file, error_message, request_id
FROM clck.operation_log
WHERE change_type = 'FAILED'
ORDER BY id DESC
LIMIT 100;
```
