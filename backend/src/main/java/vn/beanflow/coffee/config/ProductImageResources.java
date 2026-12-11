package vn.beanflow.coffee.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import vn.beanflow.coffee.service.ProductImageService;

@Configuration
public class ProductImageResources implements WebMvcConfigurer {
    private final ProductImageService images;
    public ProductImageResources(ProductImageService images) { this.images = images; }
    @Override public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String location = images.directory().toUri().toString();
        registry.addResourceHandler("/uploads/products/**").addResourceLocations(location.endsWith("/") ? location : location + "/");
    }
}
