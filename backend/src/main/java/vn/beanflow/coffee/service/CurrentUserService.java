package vn.beanflow.coffee.service;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import vn.beanflow.coffee.model.Employee;
import vn.beanflow.coffee.repository.EmployeeRepository;

@Service
@RequiredArgsConstructor
public class CurrentUserService {
    private final EmployeeRepository employees;

    public Employee require(Authentication auth) {
        return employees.findByUsernameAndActiveTrue(auth.getName())
                .orElseThrow(() -> new IllegalStateException("Tài khoản không hợp lệ"));
    }

    public StatsService.Viewer viewer(Authentication auth) {
        return new StatsService.Viewer(require(auth).getRole());
    }
}
