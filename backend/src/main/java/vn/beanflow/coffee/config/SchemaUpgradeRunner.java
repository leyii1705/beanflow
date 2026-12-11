package vn.beanflow.coffee.config;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;
import javax.sql.DataSource;

/** Migration an toàn (idempotent, không xóa dữ liệu) cho những thay đổi Hibernate ddl-auto=update không tự làm được. */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "app.startup-upgrade", havingValue = "true")
@Order(0)
@RequiredArgsConstructor
public class SchemaUpgradeRunner implements CommandLineRunner {
    private final DataSource dataSource;

    @Override
    public void run(String... args) {
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(new ClassPathResource("db/beanflow-upgrade.sql"));
        populator.setSeparator(";;");
        populator.setSqlScriptEncoding("UTF-8");
        populator.execute(dataSource);
    }
}
