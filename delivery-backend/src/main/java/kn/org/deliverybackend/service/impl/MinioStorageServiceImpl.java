package kn.org.deliverybackend.service.impl;

import io.minio.*;
import kn.org.deliverybackend.exception.InvalidRequestException;
import kn.org.deliverybackend.service.FileStorageService;
import kn.org.deliverybackend.util.ImageUploads;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class MinioStorageServiceImpl implements FileStorageService {

    private final MinioClient minioClient;
    private final ImageVariantStore imageVariants;

    @Value("${minio.bucket-name}")
    private String defaultBucket;

    /**
     * Where *this JVM* reaches MinIO. Inside Docker that is the service name
     * (http://minio:9000), which a browser cannot resolve.
     */
    @Value("${minio.url}")
    private String minioUrl;

    /**
     * Where a *browser* reaches MinIO. Defaults to {@code minio.url} so a plain
     * localhost dev setup keeps working untouched; the containerised stack sets
     * it to the published host URL (http://localhost:9000) so the URLs handed
     * back to the frontend actually load.
     */
    @Value("${minio.public-url:${minio.url}}")
    private String minioPublicUrl;

    @Override
    public String uploadFile(MultipartFile file) {
        return uploadFile(file, defaultBucket);
    }

    @Override
    public String uploadFile(MultipartFile file, String bucket) {
        if (file == null || file.isEmpty()) {
            throw new InvalidRequestException("No file was uploaded.");
        }
        ImageUploads.Kind kind;
        try (InputStream is = file.getInputStream()) {
            kind = ImageUploads.check(file.getSize(), is.readNBytes(16));
        } catch (java.io.IOException e) {
            throw new InvalidRequestException("The file couldn't be read.");
        }

        try {
            boolean found = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!found) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            }

            // Our own name and the type found in the file, never the sender's.
            String fileName = UUID.randomUUID() + "." + kind.extension();

            try (InputStream is = file.getInputStream()) {
                minioClient.putObject(
                        PutObjectArgs.builder()
                                .bucket(bucket)
                                .object(fileName)
                                .stream(is, file.getSize(), -1)
                                .contentType(kind.contentType())
                                .build()
                );
            }

            // Light copies for the pages that show it small (product and banner pictures).
            if (imageVariants.coversBucket(bucket)) {
                imageVariants.create(bucket, fileName, file.getBytes(), kind.contentType());
            }

            // Public URL, not the internal endpoint - this string is persisted and
            // served to the browser.
            return trimTrailingSlash(minioPublicUrl) + "/" + bucket + "/" + fileName;

        } catch (Exception e) {
            log.error("Error uploading file to MinIO bucket: {}", bucket, e);
            throw new RuntimeException("Could not upload file: " + e.getMessage());
        }
    }

    @Override
    public void deleteFile(String fileName, String bucket) {
        try {
            minioClient.removeObject(
                    RemoveObjectArgs.builder()
                            .bucket(bucket)
                            .object(fileName)
                            .build()
            );
            imageVariants.delete(bucket, fileName);
        } catch (Exception e) {
            log.error("Error deleting file from MinIO bucket: {}", bucket, e);
            throw new RuntimeException("Could not delete file: " + e.getMessage());
        }
    }

    @Override
    public void deleteByUrl(String url) {
        if (url == null || url.isBlank()) return;
        // Addresses end ".../<bucket>/<file>", whatever the public host in front.
        String path = java.net.URI.create(url).getPath();
        String[] parts = path.split("/");
        if (parts.length < 2) {
            log.warn("Not a stored file address, left alone: {}", url);
            return;
        }
        deleteFile(parts[parts.length - 1], parts[parts.length - 2]);
    }

    @Override
    public java.util.Optional<StoredFile> read(String url, long maxBytes) {
        if (url == null || url.isBlank()) return java.util.Optional.empty();
        String base = null;
        for (String candidate : new String[] {minioPublicUrl, minioUrl}) {
            String b = trimTrailingSlash(candidate) + "/";
            if (url.startsWith(b)) { base = b; break; }
        }
        if (base == null) return java.util.Optional.empty();   // not one of ours: never fetched
        String[] parts = url.substring(base.length()).split("[?]")[0].split("/");
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank() || parts[1].contains("..")) {
            return java.util.Optional.empty();
        }
        String bucket = parts[0];
        String name = parts[1];
        try {
            StatObjectResponse stat = minioClient.statObject(StatObjectArgs.builder().bucket(bucket).object(name).build());
            if (stat.size() > maxBytes) return java.util.Optional.empty();
            try (InputStream in = minioClient.getObject(GetObjectArgs.builder().bucket(bucket).object(name).build())) {
                return java.util.Optional.of(new StoredFile(name, stat.contentType(), in.readAllBytes()));
            }
        } catch (Exception e) {
            log.warn("Stored file {} couldn't be read: {}", url, e.getMessage());
            return java.util.Optional.empty();
        }
    }

    /** Guards against a configured URL with a trailing slash producing "//bucket". */
    private static String trimTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
