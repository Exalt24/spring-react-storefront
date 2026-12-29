package dev.dacruz.storefront.media;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.dacruz.storefront.age.AgeGate;
import dev.dacruz.storefront.catalog.Product;
import dev.dacruz.storefront.catalog.ProductRepository;
import dev.dacruz.storefront.common.NotFoundException;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Serves a product's HLS video: the master playlist, each rendition's playlist and
 * its segments. Every one of those requests passes the age gate, so a segment
 * address copied out of the network tab is as locked as the page.
 */
@RestController
@RequestMapping("/api/media")
public class MediaController {

    private static final MediaType PLAYLIST = MediaType.parseMediaType("application/vnd.apple.mpegurl");
    private static final MediaType SEGMENT = MediaType.parseMediaType("video/mp2t");
    private static final Pattern RENDITION = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private static final Pattern FILE = Pattern.compile("[A-Za-z0-9_-]{1,64}\\.(m3u8|ts)");

    private final ProductRepository products;
    private final AgeGate ageGate;
    private final Path root;

    public MediaController(ProductRepository products, AgeGate ageGate,
            @Value("${storefront.media.root}") String root) {
        this.products = products;
        this.ageGate = ageGate;
        this.root = Path.of(root).toAbsolutePath().normalize();
    }

    @GetMapping("/{sku}/{file}")
    public ResponseEntity<Resource> top(@PathVariable String sku, @PathVariable String file,
            HttpServletRequest request) {
        return serve(sku, null, file, request);
    }

    @GetMapping("/{sku}/{rendition}/{file}")
    public ResponseEntity<Resource> rendition(@PathVariable String sku, @PathVariable String rendition,
            @PathVariable String file, HttpServletRequest request) {
        return serve(sku, rendition, file, request);
    }

    private ResponseEntity<Resource> serve(String sku, String rendition, String file, HttpServletRequest request) {
        Product product = products.findBySkuAndActiveTrue(sku)
                .filter(p -> p.getVideoKey() != null)
                .orElseThrow(() -> new NotFoundException("No video for sku " + sku + "."));
        // Gate before touching the disk, so a locked video does not say which files exist.
        ageGate.require(product.getMinAge(), ageGate.verifiedAge(request));

        if (!FILE.matcher(file).matches() || (rendition != null && !RENDITION.matcher(rendition).matches())) {
            throw new NotFoundException("No such video file.");
        }
        Path folder = root.resolve(product.getVideoKey());
        Path target = (rendition == null ? folder : folder.resolve(rendition)).resolve(file).normalize();
        if (!target.startsWith(root) || !Files.isRegularFile(target)) {
            throw new NotFoundException("No such video file.");
        }

        boolean playlist = file.endsWith(".m3u8");
        // A shared cache or CDN may hold open video. Restricted video stays private.
        CacheControl cache = product.getMinAge() != null
                ? CacheControl.noStore().cachePrivate()
                : CacheControl.maxAge(playlist ? Duration.ofMinutes(1) : Duration.ofHours(1)).cachePublic();
        return ResponseEntity.ok()
                .contentType(playlist ? PLAYLIST : SEGMENT)
                .cacheControl(cache)
                .body(new FileSystemResource(target));
    }
}
