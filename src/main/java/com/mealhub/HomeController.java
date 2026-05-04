package com.mealhub;

import com.mealhub.common.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HomeController {

    @GetMapping("/")
    public ApiResponse<String> home() {
        return ApiResponse.ok("MealHub Seckill API is running. Available endpoints: " +
                "GET /api/voucher/{id}, " +
                "POST /api/seckill/{voucherId}, " +
                "POST /api/order/{orderId}/pay, " +
                "POST /api/admin/voucher/{voucherId}/stock/{stock}, " +
                "POST /api/voucher/admin/update" +
                "\n\n📱 Frontend UI: http://localhost:8080/index.html" +
                "\n📊 Actuator Metrics: http://localhost:8080/actuator" +
                "\n🗄️ H2 Console: http://localhost:8080/h2-console (JDBC: jdbc:h2:mem:mealhub)");
    }
}