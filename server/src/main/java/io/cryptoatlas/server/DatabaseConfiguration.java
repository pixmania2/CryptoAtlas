package io.cryptoatlas.server;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.io.IOException;

/** Starts the private database, unless {@code spring.datasource.url} names another one. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression("'${spring.datasource.url:}' == ''")
class DatabaseConfiguration {

    @Bean
    LocalPostgres localPostgres(Settings settings) throws IOException {
        return LocalPostgres.start(settings.home().toAbsolutePath().normalize());
    }

    @Bean
    DataSource dataSource(LocalPostgres postgres) {
        HikariDataSource source = new HikariDataSource();
        source.setJdbcUrl(postgres.url());
        source.setUsername(LocalPostgres.USER);
        source.setPassword(postgres.password());
        return source;
    }
}
