package com.yms._core.config;

import java.util.regex.Pattern;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Loads opted-in fixture data only into the designated loopback database. */
@Component
@Profile("local & !prod & !test")
@ConditionalOnProperty(name = "yms.local-seed-enabled", havingValue = "true")
class LocalSeedRunner implements ApplicationRunner {

    private static final Pattern LOCAL_URL = Pattern.compile(
            "jdbc:mysql://(?:localhost|127\\.0\\.0\\.1|\\[::1\\])(?::\\d{1,5})?/yms_local(?:\\?[^\\s]*)?",
            Pattern.CASE_INSENSITIVE);
    private final JdbcTemplate jdbc;

    LocalSeedRunner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Applies the local fixture in a single transaction after schema migration.
     *
     * @param args application arguments, which do not affect fixture selection
     * @throws IllegalStateException if the connected database is not the local fixture target
     */
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            String url = connection.getMetaData().getURL();
            if (!LOCAL_URL.matcher(url).matches() || !"yms_local".equals(connection.getCatalog())) {
                throw new IllegalStateException("Local fixtures require a loopback MySQL yms_local database.");
            }
            ResourceDatabasePopulator seed = new ResourceDatabasePopulator(
                    new ClassPathResource("db/seed/local.sql"));
            seed.setSqlScriptEncoding("UTF-8");
            seed.populate(connection);
            return null;
        });
    }
}
