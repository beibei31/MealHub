package com.mealhub.order.controller;

import com.mealhub.common.ApiResponse;
import com.mealhub.order.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/order")
@RequiredArgsConstructor
public class OrderController {
    private final OrderService orderService;

    @PostMapping("/{orderId}/pay")
    public ApiResponse<String> pay(@PathVariable Long orderId) {
        orderService.pay(orderId);
        return ApiResponse.ok("paid");
    }
}
