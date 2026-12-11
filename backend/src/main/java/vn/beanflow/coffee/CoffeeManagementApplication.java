package vn.beanflow.coffee;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import java.util.TimeZone;

@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
public class CoffeeManagementApplication {
    public static void main(String[] args) {
        // Mọi mốc thời gian (thanh toán, thống kê ngày/tuần/tháng) theo giờ Việt Nam.
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        SpringApplication.run(CoffeeManagementApplication.class, args);
    }
}
