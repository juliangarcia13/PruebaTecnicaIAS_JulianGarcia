package co.vialtra.soat.persistencia;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Número del SOAT: VS + 2 dígitos del año de expedición + 9 dígitos consecutivos.
 * El contador vive en la base de datos (las 3 instancias comparten la secuencia) y se incrementa dentro de la
 * transacción de expedición: si la transacción falla, el número no se consume (sin huecos).
 */
@Repository
public class ConsecutivoRepositorio {

    private static final long MAXIMO = 999_999_999L;

    private final JdbcClient jdbc;

    public ConsecutivoRepositorio(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public String siguienteNumero(int anioExpedicion) {
        long siguiente = jdbc.sql("""
                        INSERT INTO consecutivo_soat (anio, ultimo) VALUES (?, 1)
                        ON CONFLICT (anio) DO UPDATE SET ultimo = consecutivo_soat.ultimo + 1
                        RETURNING ultimo""")
                .param(anioExpedicion)
                .query(Long.class)
                .single();
        if (siguiente > MAXIMO) {
            throw new IllegalStateException("Consecutivo de SOAT agotado para " + anioExpedicion);
        }
        return "VS%02d%09d".formatted(anioExpedicion % 100, siguiente);
    }
}
