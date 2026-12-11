package vn.beanflow.coffee.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vn.beanflow.coffee.model.Employee;
import java.util.List;
import java.util.Optional;

public interface EmployeeRepository extends JpaRepository<Employee, Long> {
    Optional<Employee> findByUsername(String username);
    Optional<Employee> findByUsernameAndActiveTrue(String username);
    List<Employee> findByActiveTrueOrderByFullNameAsc();
}
