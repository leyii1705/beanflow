package vn.beanflow.coffee.controller;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.repository.ProductRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.product-images.directory=target/test-product-images")
class ProductImageIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ProductRepository products;
    private long productId() { return products.findAll().get(0).getId(); }
    private MockMultipartFile image(String format) throws Exception {
        BufferedImage image = new BufferedImage(3, 4, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertThat(ImageIO.write(image, format, bytes)).isTrue();
        return new MockMultipartFile("file", "photo." + format, "image/" + format, bytes.toByteArray());
    }
    @Test @WithMockUser(roles="MANAGER")
    void uploadsJpegAndPngAndRemovesImage() throws Exception {
        long id = productId();
        for (String format : new String[]{"jpeg", "png"}) {
            mvc.perform(multipart("/api/products/{id}/image", id).file(image(format)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.imageUrl").value(org.hamcrest.Matchers.startsWith("/uploads/products/")));
            assertThat(products.findById(id).orElseThrow().getImageUrl()).startsWith("/uploads/products/");
        }
        mvc.perform(delete("/api/products/{id}/image", id)).andExpect(status().isOk());
        assertThat(products.findById(id).orElseThrow().getImageUrl()).isNull();
    }
    @Test @WithMockUser(roles="MANAGER")
    void uploadsWebp() throws Exception {
        byte[] bytes = Base64.getDecoder().decode("UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA");
        mvc.perform(multipart("/api/products/{id}/image", productId()).file(new MockMultipartFile("file", "a.webp", "image/webp", bytes)))
                .andExpect(status().isOk());
    }
    @Test @WithMockUser(roles="MANAGER")
    void rejectsFakeAndOversizeFiles() throws Exception {
        mvc.perform(multipart("/api/products/{id}/image", productId()).file(new MockMultipartFile("file", "x.jpg", "image/jpeg", "not an image".getBytes())))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/products/{id}/image", productId()).file(new MockMultipartFile("file", "x.png", "image/png", new byte[5 * 1024 * 1024 + 1])))
                .andExpect(status().isBadRequest());
    }
    @Test @WithMockUser(roles="SERVER")
    void nonManagerCannotUpload() throws Exception {
        mvc.perform(multipart("/api/products/{id}/image", productId()).file(image("png"))).andExpect(status().isForbidden());
    }
}
