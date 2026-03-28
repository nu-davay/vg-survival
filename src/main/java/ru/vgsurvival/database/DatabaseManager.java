package ru.vgsurvival.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.configuration.file.FileConfiguration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.logging.Logger;

/**
 * Manages a HikariCP connection pool to a MySQL database.
 *
 * All plugin services that need persistence obtain {@link Connection} objects
 * through this manager. The pool is closed on plugin disable.
 *
 * Config keys (under {@code database.*}):
 * <pre>
 *   host, port, name, user, password
 *   pool.max-size, pool.min-idle, pool.connection-timeout,
 *   pool.idle-timeout, pool.max-lifetime
 * </pre>
 */
public final class DatabaseManager {

    private final HikariDataSource dataSource;
    private final Logger           log;

    public DatabaseManager(FileConfiguration config, Logger log) {
        this.log = log;

        String host     = config.getString("database.host",     "localhost");
        int    port     = config.getInt   ("database.port",     3306);
        String name     = config.getString("database.name",     "vgsurvival");
        String user     = config.getString("database.user",     "root");
        String password = config.getString("database.password", "");

        HikariConfig hk = new HikariConfig();
        hk.setPoolName("VGSurvival");
        hk.setJdbcUrl(String.format(
                "jdbc:mysql://%s:%d/%s"
                + "?useSSL=false"
                + "&characterEncoding=utf8"
                + "&allowPublicKeyRetrieval=true",
                host, port, name));
        hk.setUsername(user);
        hk.setPassword(password);
        hk.setDriverClassName("com.mysql.cj.jdbc.Driver");

        // Pool tuning
        hk.setMaximumPoolSize   (config.getInt ("database.pool.max-size",          10));
        hk.setMinimumIdle       (config.getInt ("database.pool.min-idle",           2));
        hk.setConnectionTimeout (config.getLong("database.pool.connection-timeout", 30_000));
        hk.setIdleTimeout       (config.getLong("database.pool.idle-timeout",      600_000));
        hk.setMaxLifetime       (config.getLong("database.pool.max-lifetime",    1_800_000));

        // Keepalive ping
        hk.setKeepaliveTime(60_000);
        hk.setConnectionTestQuery("SELECT 1");

        dataSource = new HikariDataSource(hk);
        log.info("[Database] Connected to MySQL at " + host + ":" + port + "/" + name);
    }

    // -------------------------------------------------------------------------

    /** Borrow a connection from the pool. Always close it in a try-with-resources. */
    public Connection getConnection() throws SQLException {
        return dataSource.getConnection();
    }

    /** Shut down the pool. Called on plugin disable. */
    public void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
            log.info("[Database] Connection pool closed.");
        }
    }

    public boolean isClosed() {
        return dataSource == null || dataSource.isClosed();
    }
}
