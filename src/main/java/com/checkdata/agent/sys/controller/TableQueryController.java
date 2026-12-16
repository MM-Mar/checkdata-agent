package com.checkdata.agent.sys.controller;

import com.checkdata.agent.common.R;
import com.checkdata.agent.common.audit.AuditLog;
import com.checkdata.agent.sys.dto.TableQueryDTO;
import com.checkdata.agent.sys.service.TableQueryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/data")
@RequiredArgsConstructor
public class TableQueryController {

    private final TableQueryService tableQueryService;

    @GetMapping("/tables")
    public R<List<Map<String, Object>>> listTables() {
        return R.ok(tableQueryService.listTables());
    }

    @GetMapping("/{table}/schema")
    public R<?> getSchema(@PathVariable String table) {
        try {
            return R.ok(tableQueryService.getSchema(table));
        } catch (IllegalArgumentException e) {
            return R.forbidden(e.getMessage());
        }
    }

    @GetMapping("/{table}/rows")
    public R<Map<String, Object>> pageQuery(
            @PathVariable String table,
            @Valid TableQueryDTO dto) {
        try {
            return R.ok(tableQueryService.pageQuery(table, dto));
        } catch (IllegalArgumentException e) {
            return R.forbidden(e.getMessage());
        }
    }

    @GetMapping(value = "/{table}/export", produces = "text/csv;charset=UTF-8")
    @AuditLog(module = "data", action = "export")
    public ResponseEntity<byte[]> exportCsv(
            @PathVariable String table,
            @RequestParam(required = false) Integer limit) {
        try {
            List<Map<String, Object>> rows = tableQueryService.export(table, limit);
            if (rows.isEmpty()) {
                return ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                        .body(new byte[0]);
            }
            StringBuilder sb = new StringBuilder();
            List<String> cols = rows.get(0).keySet().stream().toList();
            sb.append(String.join(",", cols)).append("\n");
            for (Map<String, Object> row : rows) {
                List<String> vals = new java.util.ArrayList<>();
                for (String c : cols) {
                    Object v = row.get(c);
                    String s = v == null ? "" : v.toString();
                    if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
                        s = "\"" + s.replace("\"", "\"\"") + "\"";
                    }
                    vals.add(s);
                }
                sb.append(String.join(",", vals)).append("\n");
            }
            byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
            byte[] body = sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] out = new byte[bom.length + body.length];
            System.arraycopy(bom, 0, out, 0, bom.length);
            System.arraycopy(body, 0, out, bom.length, body.length);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"" + table + ".csv\"")
                    .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                    .body(out);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(403).body(e.getMessage().getBytes());
        }
    }

    @PostMapping("/{table}/rows")
    @AuditLog(module = "data", action = "insert")
    public R<Map<String, Object>> insertRow(
            @PathVariable String table,
            @RequestBody Map<String, Object> data) {
        try {
            return R.ok(tableQueryService.insertRow(table, data));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @PutMapping("/{table}/rows/{pkValue}")
    @AuditLog(module = "data", action = "update")
    public R<Map<String, Object>> updateRow(
            @PathVariable String table,
            @PathVariable String pkValue,
            @RequestBody Map<String, Object> data) {
        try {
            Object pk = parsePk(pkValue);
            return R.ok(tableQueryService.updateRow(table, data, pk));
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @DeleteMapping("/{table}/rows/{pkValue}")
    @AuditLog(module = "data", action = "delete")
    public R<Void> deleteRow(
            @PathVariable String table,
            @PathVariable String pkValue) {
        try {
            Object pk = parsePk(pkValue);
            tableQueryService.deleteRow(table, pk);
            return R.ok();
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    private Object parsePk(String s) {
        if (s == null) return null;
        try { return Long.parseLong(s); } catch (Exception ignore) {}
        try { return Integer.parseInt(s); } catch (Exception ignore) {}
        return s;
    }

    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        return R.ok(tableQueryService.getOverview());
    }

    @GetMapping("/refs/scope")
    public R<Map<String, Object>> scopeRefs() {
        try {
            return R.ok(tableQueryService.getScopeRefs());
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        }
    }
    @PostMapping("/{table}/import-csv")
    @AuditLog(module = "data", action = "import")
    public R<Map<String, Object>> importCsv(
            @PathVariable String table,
            @RequestParam("file") MultipartFile file) {
        try {
            if (file == null || file.isEmpty()) {
                return R.fail("请选择要导入的 CSV 文件");
            }
            byte[] bytes = file.getBytes();
            Map<String, Object> result = tableQueryService.importCsv(table, bytes);
            result.put("table", table);
            return R.ok(result);
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }

    @GetMapping(value = "/{table}/export-excel", produces = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    @AuditLog(module = "data", action = "export")
    public ResponseEntity<byte[]> exportExcel(
            @PathVariable String table,
            @RequestParam(value = "limit", required = false) Integer limit) {
        byte[] bytes = tableQueryService.exportExcel(table, limit);
        String filename = URLEncoder.encode(table + "_export.xlsx", StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + filename)
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }

    @PostMapping(value = "/{table}/import-excel", consumes = "multipart/form-data", produces = "application/json")
    @AuditLog(module = "data", action = "import")
    public R<Map<String, Object>> importExcel(
            @PathVariable String table,
            @RequestParam("file") MultipartFile file) {
        try {
            if (file == null || file.isEmpty()) {
                return R.fail("请选择要导入的 Excel 文件");
            }
            Map<String, Object> result = tableQueryService.importExcel(table, file.getInputStream());
            return R.ok(result);
        } catch (IllegalArgumentException | SecurityException e) {
            return R.forbidden(e.getMessage());
        } catch (Exception e) {
            return R.fail(e.getMessage());
        }
    }
}