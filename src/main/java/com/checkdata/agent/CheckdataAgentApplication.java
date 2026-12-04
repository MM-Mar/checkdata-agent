package com.checkdata.agent;

import com.checkdata.agent.config.properties.*;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@MapperScan({
        "com.checkdata.agent.mapper",
        "com.checkdata.agent.sys.mapper"
})
@EnableScheduling
@EnableConfigurationProperties({
        MinioProperties.class,
        EmbeddingsStoreProperties.class,
        TavilyProperties.class,
        MultimodalProperties.class,
        SkillsProperties.class,
        FileProperties.class,
        DataAgentProperties.class
})
public class CheckdataAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(CheckdataAgentApplication.class, args);
    }
}