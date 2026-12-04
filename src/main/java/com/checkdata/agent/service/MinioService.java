package com.checkdata.agent.service;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.SetBucketPolicyArgs;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.checkdata.agent.config.properties.MinioProperties;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;

/**
 * MinIO 文件存储服务。
 * 桶策略：publicRead（图表 / 上传文件都通过 URL 直接访问）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinioService {

    private final MinioClient minioClient;
    private final MinioProperties minioProps;



    /**
     * 启动时确保 bucket 存在
     */
    public void ensureBucket() {
        try {
            if (!minioClient.bucketExists(BucketExistsArgs.builder().bucket(minioProps.bucketName()).build())) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(minioProps.bucketName()).build());
                String policy = "{\"Version\":\"2012-10-17\",\"Statement\":[{\"Effect\":\"Allow\",\"Principal\":{\"AWS\":[\"*\"]},\"Action\":[\"s3:GetObject\"],\"Resource\":[\"arn:aws:s3:::" + minioProps.bucketName() + "/*\"]}]}";
                minioClient.setBucketPolicy(SetBucketPolicyArgs.builder()
                        .bucket(minioProps.bucketName()).config(policy).build());
                log.info("[checkdata-agent] MinIO bucket 创建完成: {}", minioProps.bucketName());
            }
        } catch (Exception e) {
            log.error("[checkdata-agent] MinIO bucket 检查/创建失败: {}", e.getMessage(), e);
            throw new RuntimeException("MinIO 初始化失败: " + e.getMessage(), e);
        }
    }

    /**
     * 上传文件，返回完整 URL
     */
    public String uploadFile(MultipartFile file, String objectName) throws Exception {
        ensureBucket();
        minioClient.putObject(PutObjectArgs.builder()
                .bucket(minioProps.bucketName())
                .object(objectName)
                .stream(file.getInputStream(), file.getSize(), -1)
                .contentType(file.getContentType())
                .build());
        String cleanEndpoint = minioProps.endpoint().endsWith("/") ? minioProps.endpoint().substring(0, minioProps.endpoint().length() - 1) : minioProps.endpoint();
        return String.format("%s/%s/%s", cleanEndpoint, minioProps.bucketName(), objectName);
    }

    /**
     * 下载文件流
     */
    public InputStream downloadFile(String objectName) throws Exception {
        GetObjectResponse response = minioClient.getObject(GetObjectArgs.builder()
                .bucket(minioProps.bucketName())
                .object(objectName)
                .build());
        return response;
    }

    /**
     * 删除文件
     */
    public void deleteFile(String objectName) throws Exception {
        minioClient.removeObject(RemoveObjectArgs.builder()
                .bucket(minioProps.bucketName())
                .object(objectName)
                .build());
    }
}