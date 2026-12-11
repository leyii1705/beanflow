package vn.beanflow.coffee.controller;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.beanflow.coffee.service.InventoryWarningService;

@RestController
@RequestMapping("/api/inventory")
@RequiredArgsConstructor
public class InventoryWarningController {
    private final InventoryWarningService warnings;
    @GetMapping("/warnings")
    public List<InventoryWarningService.Warning> list() { return warnings.list(); }
}
