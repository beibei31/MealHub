package com.mealhub.reconcile;

import com.mealhub.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/reconcile")
public class ReconcileController {
    private final SeckillReconcileService seckillReconcileService;

    @GetMapping("/seckill/{voucherId}")
    public ApiResponse<SeckillReconcileService.ReconcileResult> reconcileSeckill(
            @PathVariable Long voucherId,
            @RequestParam int initialStock) {
        return ApiResponse.ok(seckillReconcileService.reconcile(voucherId, initialStock));
    }
}
