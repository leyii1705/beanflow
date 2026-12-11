package vn.beanflow.coffee.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.service.CurrentUserService;
import vn.beanflow.coffee.service.StatsService;
import java.time.LocalDate;

/** Báo cáo ngày/tuần/tháng – cùng StatsService với Dashboard và Trợ lý AI. */
@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
public class ReportController {
    private final StatsService stats;
    private final CurrentUserService users;

    @GetMapping("/summary")
    public StatsService.Summary summary(@RequestParam(defaultValue = "day") String period,
                                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                        Authentication auth) {
        return stats.summary(StatsService.Period.parse(period), date, users.viewer(auth));
    }
}
