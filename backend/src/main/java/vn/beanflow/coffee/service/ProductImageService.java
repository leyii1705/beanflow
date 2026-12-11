package vn.beanflow.coffee.service;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Locale;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import vn.beanflow.coffee.model.Product;
import vn.beanflow.coffee.repository.ProductRepository;

@Service
public class ProductImageService {
    private final ProductRepository products;
    private final Path directory;
    public ProductImageService(ProductRepository products, @Value("${app.product-images.directory:uploads/products}") String directory) {
        this.products = products;
        this.directory = Path.of(directory).toAbsolutePath().normalize();
    }
    public Path directory() { return directory; }

    @Transactional
    public Product upload(long id, MultipartFile file) throws IOException {
        Product product = products.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (file.isEmpty() || file.getSize() > 5L * 1024 * 1024)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ảnh phải có dung lượng từ 1 byte đến 5 MB");
        BufferedImage image;
        try (ImageInputStream stream = ImageIO.createImageInputStream(new ByteArrayInputStream(file.getBytes()))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ảnh không hợp lệ");
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("jpeg") && !format.equals("png") && !format.equals("webp"))
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chỉ chấp nhận JPG, PNG hoặc WebP");
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > 10000 || height > 10000 || (long) width * height > 24000000)
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Kích thước ảnh quá lớn");
                image = reader.read(0);
                if (image == null) throw new IOException("Invalid image");
            } finally { reader.dispose(); }
        } catch (ResponseStatusException ex) { throw ex; }
        catch (Exception ex) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không thể đọc ảnh", ex); }
        double scale = Math.min(1.0, 800.0 / Math.max(image.getWidth(), image.getHeight()));
        BufferedImage result = new BufferedImage(Math.max(1, (int) Math.round(image.getWidth() * scale)),
                Math.max(1, (int) Math.round(image.getHeight() * scale)), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = result.createGraphics();
        try { graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(image, 0, 0, result.getWidth(), result.getHeight(), null);
        } finally { graphics.dispose(); }
        Files.createDirectories(directory);
        String filename = UUID.randomUUID() + ".png";
        Path target = directory.resolve(filename);
        try {
            if (!ImageIO.write(result, "png", target.toFile())) throw new IOException("PNG writer unavailable");
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void afterCompletion(int status) {
                        if (status != STATUS_COMMITTED) {
                            try { Files.deleteIfExists(target); } catch (IOException ignored) { }
                        }
                    }
                });
            product.setImageUrl("/uploads/products/" + filename);
            return products.saveAndFlush(product);
        } catch (Exception ex) { Files.deleteIfExists(target); throw ex; }
    }

    @Transactional
    public Product remove(long id) {
        Product product = products.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        product.setImageUrl(null);
        return products.save(product);
    }
}
