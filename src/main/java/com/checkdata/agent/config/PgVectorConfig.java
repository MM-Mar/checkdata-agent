package com.checkdata.agent.config;

import com.zaxxer.hikari.HikariDataSource;
import com.checkdata.agent.config.properties.EmbeddingsStoreProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration
@ConditionalOnProperty(name = "embeddings.store.host")
public class PgVectorConfig {

    @Bean(name = "pgVectorJdbcTemplate")
    public JdbcTemplate pgVectorJdbcTemplate(EmbeddingsStoreProperties props) {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl("jdbc:postgresql://" + props.host() + ":" + props.port() + "/" + props.database());
        ds.setUsername(props.user());
        ds.setPassword(props.password());
        ds.setDriverClassName("org.postgresql.Driver");
        ds.setMaximumPoolSize(20);
        ds.setMinimumIdle(2);
        ds.setPoolName("checkdata-agent-PgVectorPool");
        return new JdbcTemplate(ds);
    }
}