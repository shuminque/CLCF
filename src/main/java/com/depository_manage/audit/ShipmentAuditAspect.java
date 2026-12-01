package com.depository_manage.audit;

import com.depository_manage.entity.ShipmentDetails;
import com.depository_manage.pojo.UserP;
import com.depository_manage.security.bean.UserToken;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import javax.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Audits committed material changes at the service boundary, including PC/PDA/import callers. */
@Aspect
@Component
public class ShipmentAuditAspect {
    private static final Logger log = LoggerFactory.getLogger(ShipmentAuditAspect.class);
    private static final String REQUEST_ID = ShipmentAuditAspect.class.getName() + ".requestId";
    private static final String SERVICE_AUDITED = ShipmentAuditAspect.class.getName() + ".serviceAudited";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final Map<String, String> OPERATIONS = new HashMap<>();
    static {
        OPERATIONS.put("saveShipmentDetail", "新增");
        OPERATIONS.put("saveAll", "批量新增");
        OPERATIONS.put("updateShipmentDetail", "编辑");
        OPERATIONS.put("deleteShipmentDetailById", "删除");
        OPERATIONS.put("batchDeleteShipmentDetails", "批量删除");
        OPERATIONS.put("updateOperationTypeByUniqueIdentifier", "入库");
        OPERATIONS.put("stockOut", "出库");
        OPERATIONS.put("tuiHuo", "退货");
        OPERATIONS.put("transfer", "转库");
        OPERATIONS.put("returnToStock", "返库");
        OPERATIONS.put("updateInvoiceApplication", "更新结算及单价");
        OPERATIONS.put("updateUnitPrice", "更新单价");
        OPERATIONS.put("handleFileUpload", "导入");
        OPERATIONS.put("freeUpod", "导入");
    }

    private final ShipmentAuditRepository repository;
    private final ObjectMapper json;
    private final TransactionTemplate changes;
    private final TransactionTemplate failures;

    public ShipmentAuditAspect(ShipmentAuditRepository repository, ObjectMapper json,
                               @Qualifier("clckTransactionManager") PlatformTransactionManager transactions) {
        this.repository = repository;
        this.json = json.copy().setDateFormat(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS"))
                .setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        this.changes = new TransactionTemplate(transactions);
        this.failures = new TransactionTemplate(transactions);
        this.failures.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Around("execution(public * com.depository_manage.service.clck.ShipmentDetailsService+.*(..))")
    public Object audit(ProceedingJoinPoint call) throws Throwable {
        String method = call.getSignature().getName();
        if (!OPERATIONS.containsKey(method)) return call.proceed();
        Context context = new Context(method, call.getArgs());
        ServletRequestAttributes attributes = requestAttributes();
        if (attributes != null) attributes.getRequest().setAttribute(SERVICE_AUDITED, true);
        try {
            return changes.execute(status -> {
                try {
                    Scope scope = scope(method, call.getArgs());
                    context.targetData = json.writeValueAsString(scope.parameters);
                    Map<Integer, Map<String, Object>> before = scope.read(repository, true);
                    Object result = call.proceed();
                    Map<Integer, Map<String, Object>> after = after(method, call.getArgs(), scope, before);
                    appendChanges(context, before, after);
                    return result;
                } catch (Throwable error) {
                    // Checked business exceptions must roll back both changes and success audit rows, too.
                    throw new AuditInvocationException(error);
                }
            });
        } catch (Throwable error) {
            Throwable original = error instanceof AuditInvocationException ? error.getCause() : error;
            try {
                failures.execute(status -> {
                    String message = original.getClass().getSimpleName();
                    if (original.getClass() == Exception.class || original.getClass() == IllegalArgumentException.class) {
                        message += ": " + original.getMessage();
                    }
                    repository.append(Collections.singletonList(context.row("FAILED", targetId(method, call.getArgs()),
                            targetMaterial(method, call.getArgs()), null, null, clip(message, 1000))));
                    return null;
                });
            } catch (RuntimeException loggingError) {
                original.addSuppressed(loggingError);
                log.error("Failed to persist material audit failure; requestId={}", context.requestId, loggingError);
            }
            throw original;
        }
    }

    // Invalid Excel files fail before saveAll is called, so retain these attempts separately.
    @Around("execution(public * com.depository_manage.controller.FileUploadController.*(..))")
    public Object auditImport(ProceedingJoinPoint call) throws Throwable {
        Context context = new Context(call.getSignature().getName(), call.getArgs());
        Object result;
        try {
            result = call.proceed();
        } catch (Throwable error) {
            appendImportFailure(context, error.getClass().getSimpleName());
            throw error;
        }
        if (result instanceof ResponseEntity && ((ResponseEntity<?>) result).getStatusCodeValue() >= 400) {
            appendImportFailure(context, "HTTP " + ((ResponseEntity<?>) result).getStatusCodeValue());
        }
        return result;
    }

    private void appendImportFailure(Context context, String error) {
        ServletRequestAttributes attributes = requestAttributes();
        if (attributes != null && Boolean.TRUE.equals(attributes.getRequest().getAttribute(SERVICE_AUDITED))) return;
        try {
            failures.execute(status -> {
                repository.append(Collections.singletonList(context.row("FAILED", null, null, null, null, error)));
                return null;
            });
        } catch (RuntimeException loggingError) {
            log.error("Failed to persist import audit failure; requestId={}", context.requestId, loggingError);
        }
    }

    private static ServletRequestAttributes requestAttributes() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes
                ? (ServletRequestAttributes) RequestContextHolder.getRequestAttributes() : null;
    }

    private Scope scope(String method, Object[] args) {
        switch (method) {
            case "saveAll":
            case "saveShipmentDetail":
                return ids(Collections.emptyList()); // INSERT cannot overwrite an existing record.
            case "updateShipmentDetail":
                return ids(Collections.singletonList(((ShipmentDetails) args[0]).getId()));
            case "deleteShipmentDetailById":
                return ids(Collections.singletonList(args[0]));
            case "batchDeleteShipmentDetails":
                return ids((Collection<?>) args[0]);
            case "updateInvoiceApplication":
                Map<String, Object> values = new HashMap<>();
                String[] names = {"arrival", "mill", "grade", "dimensions", "trade", "customer"};
                for (int i = 0; i < names.length; i++) values.put(names[i], args[i]);
                values.put("price", args[7]);
                String where = "arrival_date = :arrival AND steel_mill = :mill AND steel_grade = :grade"
                        + " AND dimensions = :dimensions AND trade_mode = :trade AND unit_price = :price";
                boolean merge = (Boolean) args[9];
                if (!merge || (args[5] != null && !args[5].toString().isEmpty())) where += " AND COALESCE(customer, '') = :customer";
                if (merge) {
                    if (args[10] == null) where += " AND invoice_application IS NULL";
                    else { where += " AND invoice_application = :invoice"; values.put("invoice", args[10]); }
                }
                return new Scope(where, values);
            default:
                return new Scope("unique_identifier = :uid", Collections.singletonMap("uid", args[0]));
        }
    }

    private Map<Integer, Map<String, Object>> after(String method, Object[] args, Scope scope,
                                                   Map<Integer, Map<String, Object>> before) {
        if (method.equals("saveAll") || method.equals("saveShipmentDetail")) {
            List<ShipmentDetails> inserted = method.equals("saveAll") ? castShipments(args[0])
                    : Collections.singletonList((ShipmentDetails) args[0]);
            List<Integer> keys = new ArrayList<>();
            for (ShipmentDetails detail : inserted) {
                if (detail.getId() == null) throw new IllegalStateException("Missing generated material ID for audit");
                keys.add(detail.getId());
            }
            return ids(keys).read(repository, false);
        }
        if (method.equals("updateShipmentDetail") || method.equals("deleteShipmentDetailById")
                || method.equals("batchDeleteShipmentDetails") || method.equals("updateInvoiceApplication")) {
            return ids(before.keySet()).read(repository, false);
        }
        // Stock operations append a new flow under the existing material ID.
        return scope.read(repository, false);
    }

    @SuppressWarnings("unchecked")
    private List<ShipmentDetails> castShipments(Object value) { return (List<ShipmentDetails>) value; }

    private static Scope ids(Collection<?> values) {
        return values.isEmpty() ? new Scope("1 = 0", Collections.emptyMap())
                : new Scope("id IN (:ids)", Collections.singletonMap("ids", values));
    }

    private void appendChanges(Context context, Map<Integer, Map<String, Object>> before,
                               Map<Integer, Map<String, Object>> after) throws JsonProcessingException {
        Set<Integer> keys = new LinkedHashSet<>(before.keySet());
        keys.addAll(after.keySet());
        List<Object[]> rows = new ArrayList<>();
        for (Integer key : keys) {
            Map<String, Object> old = before.get(key), current = after.get(key);
            if (Objects.equals(old, current)) continue;
            String type = old == null ? "INSERT" : current == null ? "DELETE" : "UPDATE";
            Map<String, Object> data = current == null ? old : current;
            rows.add(context.row(type, key, (String) data.get("unique_identifier"),
                    old == null ? null : json.writeValueAsString(old),
                    current == null ? null : json.writeValueAsString(current), null));
        }
        if (rows.isEmpty()) rows.add(context.row("NO_CHANGE", context.targetId, context.targetMaterial, null, null, null));
        repository.append(rows);
    }

    private static Integer targetId(String method, Object[] args) {
        if (method.equals("deleteShipmentDetailById")) return (Integer) args[0];
        if (method.equals("updateShipmentDetail")) return ((ShipmentDetails) args[0]).getId();
        return null;
    }

    private static String targetMaterial(String method, Object[] args) {
        if (method.equals("saveShipmentDetail") || method.equals("updateShipmentDetail"))
            return ((ShipmentDetails) args[0]).getUniqueIdentifier();
        return Arrays.asList("updateOperationTypeByUniqueIdentifier", "stockOut", "tuiHuo", "transfer", "returnToStock", "updateUnitPrice")
                .contains(method) ? (String) args[0] : null;
    }

    private static String clip(String value, int limit) { return value == null ? null : value.substring(0, Math.min(value.length(), limit)); }

    private static class Scope {
        final String where;
        final Map<String, ?> parameters;
        Scope(String where, Map<String, ?> parameters) { this.where = where; this.parameters = parameters; }
        Map<Integer, Map<String, Object>> read(ShipmentAuditRepository repository, boolean lock) {
            return repository.snapshot(where, parameters, lock);
        }
    }

    private static class AuditInvocationException extends RuntimeException {
        AuditInvocationException(Throwable cause) { super(cause); }
    }

    private static class Context {
        final String requestId, time, account, userName, operation, httpMethod, path, ip, file, method, targetMaterial;
        final Integer userId, targetId;
        String targetData;
        Context(String method, Object[] args) {
            this.method = method;
            this.time = LocalDateTime.now(ZoneId.of("Asia/Shanghai")).format(TIME);
            this.targetId = targetId(method, args);
            this.targetMaterial = targetMaterial(method, args);
            ServletRequestAttributes attributes = requestAttributes();
            HttpServletRequest request = attributes == null ? null : attributes.getRequest();
            if (request != null && request.getAttribute(REQUEST_ID) == null) request.setAttribute(REQUEST_ID, UUID.randomUUID().toString());
            requestId = request == null ? UUID.randomUUID().toString() : request.getAttribute(REQUEST_ID).toString();
            UserToken token = request != null && request.getAttribute("userToken") instanceof UserToken
                    ? (UserToken) request.getAttribute("userToken") : null;
            UserP user = token == null ? null : token.getUser();
            userId = user == null ? null : user.getId();
            account = clip(token != null && token.getPrincipal() != null ? token.getPrincipal() : request == null ? "SYSTEM" : "UNKNOWN", 255);
            userName = user == null ? null : clip(user.getUname(), 255);
            httpMethod = request == null ? null : clip(request.getMethod(), 16);
            path = request == null ? null : clip(request.getRequestURI(), 512);
            ip = request == null ? null : clip(request.getRemoteAddr(), 64);
            MultipartFile upload = request instanceof MultipartHttpServletRequest ? ((MultipartHttpServletRequest) request).getFile("file")
                    : args.length > 0 && args[0] instanceof MultipartFile ? (MultipartFile) args[0] : null;
            String filename = upload == null ? null : upload.getOriginalFilename();
            file = filename == null ? null : clip(filename.replace('\\', '/').replaceAll("^.*/", ""), 255);
            operation = method.equals("updateOperationTypeByUniqueIdentifier") && args[1] != null ? clip(args[1].toString(), 64)
                    : method.equals("saveAll") && path != null && path.startsWith("/upload") ? "导入"
                    : method.equals("saveAll") && path != null && path.endsWith("/returnPC") ? "返库新增" : OPERATIONS.get(method);
        }
        Object[] row(String type, Integer recordId, String material, String before, String after, String error) {
            return new Object[]{requestId, time, userId, account, userName, operation, type, recordId, clip(material, 255),
                    httpMethod, path, ip, file, method, targetData, before, after, error};
        }
    }
}
