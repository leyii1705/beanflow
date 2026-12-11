package vn.beanflow.coffee.controller;

import jakarta.validation.Valid;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.model.Employee;
import vn.beanflow.coffee.repository.EmployeeRepository;
import java.util.List;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/api/employees")
@RequiredArgsConstructor
public class EmployeeController {
    private final EmployeeRepository repository;
    private final PasswordEncoder passwordEncoder;
    public record Update(@NotBlank String fullName, @NotBlank String username, String phone,
                         @NotNull Employee.Role role, boolean active, String password) {}

    @GetMapping
    public List<Employee> list() {
        return repository.findByActiveTrueOrderByFullNameAsc();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Employee create(@Valid @RequestBody Employee employee) {
        employee.setId(null);
        employee.setPassword(passwordEncoder.encode(employee.getPassword()));
        return repository.save(employee);
    }

    @PutMapping("/{id}")
    public Employee update(@PathVariable Long id, @Valid @RequestBody Update input) {
        Employee employee = repository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy nhân viên: " + id));
        employee.setFullName(input.fullName());
        employee.setUsername(input.username());
        employee.setPhone(input.phone());
        employee.setRole(input.role());
        employee.setActive(input.active());
        if (input.password() != null && !input.password().isBlank()) {
            employee.setPassword(passwordEncoder.encode(input.password()));
        }
        return repository.save(employee);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivate(@PathVariable Long id) {
        Employee employee = repository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy nhân viên: " + id));
        employee.setActive(false);
        repository.save(employee);
    }
}
