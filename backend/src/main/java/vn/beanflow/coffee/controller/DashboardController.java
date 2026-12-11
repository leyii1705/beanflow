package vn.beanflow.coffee.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.dto.ApiDtos.DashboardResponse;
import vn.beanflow.coffee.service.CurrentUserService;
import vn.beanflow.coffee.service.StatsService;

/** Tóm tắt hôm nay; tính bằng StatsService (cùng quy tắc với Báo cáo và AI). */
@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardController {
    private final StatsService stats;
    private final CurrentUserService users;

    @GetMapping
    public DashboardResponse dashboard(Authentication auth) {
        var summary = stats.summary(StatsService.Period.DAY, StatsService.today(), users.viewer(auth));
        long lowStock = stats.stock().stream().filter(s -> s.storageLow() || s.barLow()).count();
        return new DashboardResponse(summary.current().revenue(), summary.current().orderCount(),
                summary.current().averageOrderValue(), lowStock, summary.internalQr().orderCount(), summary.internalQr().amount(),
                summary.recorded().orderCount(), summary.recorded().amount(),
                summary.cost(), summary.profit(), summary.costComplete(), summary.costNote(), summary.costCoverage(),
                summary.recorded().testAmount(), summary.recorded().realRevenue());
    }
}
