package co.vialtra.soat.persistencia;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

/**
 * Idempotencia en la base de datos compartida (no en memoria de la instancia, la falla de soat-legacy).
 * Se escribe en la MISMA transacción que el SOAT: o quedan ambos o ninguno.
 */
@Repository
public class IdempotenciaRepositorio {

    public record Previa(String hashSolicitud, String soatId) {
    }

    private final JdbcClient jdbc;

    public IdempotenciaRepositorio(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Intenta reservar la clave. Si otra transacción la está usando, PostgreSQL bloquea este INSERT hasta que
     * aquella termine: el reenvío del canal (corte a los 4 s) espera y luego recibe la misma respuesta.
     *
     * @return vacío si la reserva es nueva; la solicitud previa si la clave ya existía.
     */
    public Optional<Previa> reservar(String canal, UUID clave, String hash, String soatId) {
        int insertadas = jdbc.sql("""
                        INSERT INTO idempotencia (canal, clave, hash_solicitud, soat_id)
                        VALUES (?, ?, ?, ?) ON CONFLICT (canal, clave) DO NOTHING""")
                .params(canal, clave, hash, soatId)
                .update();
        if (insertadas == 1) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT hash_solicitud, soat_id FROM idempotencia WHERE canal = ? AND clave = ?")
                .params(canal, clave)
                .query((rs, i) -> new Previa(rs.getString(1), rs.getString(2)))
                .optional();
    }
}
