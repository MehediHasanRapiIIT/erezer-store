package kn.org.deliverybackend.service.impl;

import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.Item;
import kn.org.deliverybackend.util.ImageVariants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the light copies ({@link ImageVariants}) of every product and banner picture beside it in MinIO:
 * {@code product-images/abc.png} has {@code product-images/sm/abc.png}. The shop's lists ask for the copy and fall
 * back to the original when there is none; the original itself is never changed.
 *
 * <p>Made when a picture is uploaded, removed with it, and, for pictures uploaded before copies existed, made by
 * {@link #backfill} once after start-up, one picture at a time so the server stays responsive.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ImageVariantStore {

    /** Copies are never changed under the same name, so phones may keep them for a year. */
    private static final Map<String, String> CACHE_FOREVER = Map.of("Cache-Control", "public, max-age=31536000, immutable");
    /** Originals larger than this are left without copies (the page shows the original). */
    private static final long MAX_ORIGINAL_BYTES = 40L * 1024 * 1024;

    private final MinioClient minioClient;

    @Value("${minio.bucket-name}")
    private String productBucket;

    @Value("${minio.banner-bucket-name}")
    private String bannerBucket;

    @Value("${app.images.backfill.enabled:true}")
    private boolean backfillEnabled;

    /** True for the buckets whose pictures get copies: products (and categories, outlets…) and banners. */
    public boolean coversBucket(String bucket) {
        return productBucket.equals(bucket) || bannerBucket.equals(bucket);
    }

    /** Makes and stores the copies of one picture. Never throws: without copies the page shows the original. */
    public void create(String bucket, String name, byte[] original, String contentType) {
        if (!coversBucket(bucket) || name.contains("/")) return;
        try {
            Map<String, ImageVariants.Variant> copies = ImageVariants.make(original, contentType);
            if (copies.isEmpty()) {
                // A WebP, an animated GIF, a file Java can't read: the "copy" is the original itself, so a
                // list never asks for a copy that isn't there, and this picture isn't tried again at every start.
                for (String size : ImageVariants.SIZES.keySet()) {
                    copies.put(size, new ImageVariants.Variant(original,
                            contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType));
                }
            }
            for (Map.Entry<String, ImageVariants.Variant> copy : copies.entrySet()) {
                byte[] bytes = copy.getValue().bytes();
                minioClient.putObject(PutObjectArgs.builder()
                        .bucket(bucket)
                        .object(ImageVariants.objectName(copy.getKey(), name))
                        .stream(new ByteArrayInputStream(bytes), bytes.length, -1)
                        .contentType(copy.getValue().contentType())
                        .headers(CACHE_FOREVER)
                        .build());
            }
        } catch (Exception e) {
            log.warn("Light copies of {}/{} not made: {}", bucket, name, e.getMessage());
        }
    }

    /** Removes the copies of a picture that is being deleted. */
    public void delete(String bucket, String name) {
        if (!coversBucket(bucket) || name.contains("/")) return;
        for (String size : ImageVariants.SIZES.keySet()) {
            try {
                minioClient.removeObject(RemoveObjectArgs.builder().bucket(bucket)
                        .object(ImageVariants.objectName(size, name)).build());
            } catch (Exception e) {
                log.debug("Copy {}/{} of {} not removed: {}", size, name, bucket, e.getMessage());
            }
        }
    }

    /** Makes the copies the pictures already stored don't have yet, in the background, after start-up. */
    @EventListener(ApplicationReadyEvent.class)
    public void startBackfill() {
        if (!backfillEnabled) return;
        Thread t = new Thread(this::backfill, "image-copies");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** Goes through every product and banner picture once; returns how many got copies. */
    int backfill() {
        int made = 0;
        for (String bucket : Set.of(productBucket, bannerBucket)) {
            try {
                if (!minioClient.bucketExists(io.minio.BucketExistsArgs.builder().bucket(bucket).build())) continue;
                // Top level only: the copies live in folders, which come back as directories here.
                Iterable<Result<Item>> items = minioClient.listObjects(ListObjectsArgs.builder().bucket(bucket).recursive(false).build());
                for (Result<Item> r : items) {
                    Item item = r.get();
                    if (item.isDir() || item.objectName().contains("/")) continue;
                    if (hasAllCopies(bucket, item.objectName())) continue;
                    if (item.size() > MAX_ORIGINAL_BYTES) continue;
                    StatObjectResponse stat = minioClient.statObject(StatObjectArgs.builder().bucket(bucket).object(item.objectName()).build());
                    byte[] bytes;
                    try (InputStream in = minioClient.getObject(GetObjectArgs.builder().bucket(bucket).object(item.objectName()).build())) {
                        bytes = in.readAllBytes();
                    }
                    create(bucket, item.objectName(), bytes, stat.contentType());
                    made++;
                    if (made % 50 == 0) log.info("Light copies made for {} pictures so far", made);
                    Thread.sleep(40);   // leave the one CPU to the shop's customers
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return made;
            } catch (Exception e) {
                log.warn("Light copies for bucket {} stopped: {}", bucket, e.getMessage());
            }
        }
        if (made > 0) log.info("Light copies made for {} pictures", made);
        return made;
    }

    private boolean hasAllCopies(String bucket, String name) throws Exception {
        for (String size : List.copyOf(ImageVariants.SIZES.keySet())) {
            try {
                minioClient.statObject(StatObjectArgs.builder().bucket(bucket).object(ImageVariants.objectName(size, name)).build());
            } catch (ErrorResponseException e) {
                if ("NoSuchKey".equals(e.errorResponse().code())) return false;
                throw e;
            }
        }
        return true;
    }
}
