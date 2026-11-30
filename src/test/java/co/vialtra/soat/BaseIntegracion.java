package co.vialtra.soat;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;

/**
 * Base de las pruebas de integración: PostgreSQL real (binario embebido, sin Docker) compartido por todas
 * las clases de prueba, con las migraciones de Flyway y los datos semilla.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public abstract class BaseIntegracion {

    private static final EmbeddedPostgres POSTGRES;

    static {
        try {
            POSTGRES = EmbeddedPostgres.builder().start();
        } catch (IOException e) {
            throw new IllegalStateException("No fue posible iniciar PostgreSQL embebido", e);
        }
    }

    @DynamicPropertySource
    static void baseDeDatos(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
    }

    @Autowired
    protected JdbcClient jdbc;

    /** Deja solo los datos semilla para que cada prueba sea independiente. */
    @BeforeEach
    void limpiar() {
        jdbc.sql("DELETE FROM idempotencia").update();
        jdbc.sql("DELETE FROM soat WHERE canal <> 'LEGADO'").update();
        jdbc.sql("UPDATE consecutivo_soat SET ultimo = 214876 WHERE anio = 2026").update();
    }
}
