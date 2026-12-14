package org.dromara.djs.store.returns.record.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.djs.store.returns.record.domain.query.ReturnRecordQuery;
import org.dromara.djs.store.returns.record.domain.vo.ReturnRecordVo;
import org.dromara.djs.store.returns.record.service.WarehouseReturnRecordService;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
@RequestMapping("/djs/warehouse/returnRecord")
public class WarehouseReturnRecordController {

    private final WarehouseReturnRecordService service;

    @SaCheckPermission("djs:warehouse:returnRecord:list")
    @GetMapping("/list")
    public TableDataInfo<ReturnRecordVo> list(ReturnRecordQuery query, PageQuery page) {
        return service.list(query, page);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<R<Void>> reportError(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(R.fail(error.getStatusCode().value(), error.getReason()));
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<R<Void>> invalidParameter() {
        return ResponseEntity.badRequest().body(R.fail(400, "退回记录查询参数格式错误"));
    }
}
