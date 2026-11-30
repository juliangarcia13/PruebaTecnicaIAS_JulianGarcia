package co.vialtra.soat.persistencia;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public class SoatRepositorio {

    private static final String COLUMNAS = """
            id, numero, placa, tipo_doc, documento_cifrado, tomador, celular_cifrado, correo,
            fecha_expedicion, inicio_vigencia, fin_vigencia, anio_tarifa, prima, contribucion, tasa_registro, total,
            estado, motivo_rechazo, estado_registro, registro_id, registro_intentos, registro_detalle, canal, creado_en""";

    private static final RowMapper<SoatRegistro> MAPPER = (rs, i) -> new SoatRegistro(
            rs.getString("id"),
            rs.getString("numero"),
            rs.getString("placa"),
            rs.getString("tipo_doc"),
            rs.getString("documento_cifrado"),
            rs.getString("tomador"),
            rs.getString("celular_cifrado"),
            rs.getString("correo"),
            fecha(rs.getDate("fecha_expedicion")),
            fecha(rs.getDate("inicio_vigencia")),
            fecha(rs.getDate("fin_vigencia")),
            (Integer) rs.getObject("anio_tarifa", Integer.class),
            rs.getLong("prima"),
            rs.getLong("contribucion"),
            rs.getLong("tasa_registro"),
            rs.getLong("total"),
            rs.getString("estado"),
            rs.getString("motivo_rechazo"),
            rs.getString("estado_registro"),
            rs.getString("registro_id"),
            rs.getInt("registro_intentos"),
            rs.getString("registro_detalle"),
            rs.getString("canal"),
            rs.getTimestamp("creado_en").toInstant());

    private final JdbcClient jdbc;

    public SoatRepositorio(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** fin_vigencia del SOAT EXPEDIDO más reciente de la placa (usa el índice parcial ix_soat_placa_fin_vigencia). */
    public Optional<LocalDate> finVigenciaMasReciente(String placa) {
        return jdbc.sql("""
                        SELECT fin_vigencia FROM soat
                        WHERE placa = ? AND estado = 'EXPEDIDO'
                        ORDER BY fin_vigencia DESC LIMIT 1""")
                .param(placa)
                .query((rs, i) -> rs.getDate(1).toLocalDate())
                .optional();
    }

    /** Si queda PENDIENTE, entra a la cola de registro con próximo intento = now() de la base de datos. */
    public void insertar(SoatRegistro s) {
        jdbc.sql("""
                        INSERT INTO soat (id, numero, placa, tipo_doc, documento_cifrado, tomador, celular_cifrado, correo,
                            fecha_expedicion, inicio_vigencia, fin_vigencia, anio_tarifa, prima, contribucion,
                            tasa_registro, total, estado, motivo_rechazo, estado_registro, registro_proximo_intento, canal)
                        VALUES (:id, :numero, :placa, :tipoDoc, :documento, :tomador, :celular, :correo,
                            :expedicion, :inicio, :fin, :anioTarifa, :prima, :contribucion,
                            :tasa, :total, :estado, :motivo, :estadoRegistro,
                            CASE WHEN :estadoRegistro = 'PENDIENTE' THEN now() END, :canal)""")
                .param("id", s.id())
                .param("numero", s.numero())
                .param("placa", s.placa())
                .param("tipoDoc", s.tipoDocumento())
                .param("documento", s.documentoCifrado())
                .param("tomador", s.tomador())
                .param("celular", s.celularCifrado())
                .param("correo", s.correo())
                .param("expedicion", Date.valueOf(s.fechaExpedicion()))
                .param("inicio", s.inicioVigencia() == null ? null : Date.valueOf(s.inicioVigencia()))
                .param("fin", s.finVigencia() == null ? null : Date.valueOf(s.finVigencia()))
                .param("anioTarifa", s.anioTarifa())
                .param("prima", s.prima())
                .param("contribucion", s.contribucion())
                .param("tasa", s.tasaRegistro())
                .param("total", s.total())
                .param("estado", s.estado())
                .param("motivo", s.motivoRechazo())
                .param("estadoRegistro", s.estadoRegistro())
                .param("canal", s.canal())
                .update();
    }

    public Optional<SoatRegistro> buscarPorId(String id) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM soat WHERE id = ?").param(id).query(MAPPER).optional();
    }

    public Optional<SoatRegistro> buscarPorNumero(String numero) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM soat WHERE numero = ?").param(numero).query(MAPPER).optional();
    }

    // ---------- Cola de registro en el RVP (outbox) ----------

    /**
     * Reclama atómicamente hasta {@code lote} SOAT pendientes cuyo próximo intento ya llegó y los "arrienda"
     * durante {@code arriendo}: otra instancia no los toma (SKIP LOCKED + fecha corrida). Si la instancia muere
     * a mitad del intento, el arriendo vence y otra lo retoma; el RVP responde 409 si ya había quedado registrado.
     */
    public List<SoatRegistro> reclamarPendientes(int lote, Duration arriendo) {
        return jdbc.sql("""
                        UPDATE soat SET registro_proximo_intento = now() + make_interval(secs => :arriendo)
                        WHERE id IN (
                            SELECT id FROM soat
                            WHERE estado_registro = 'PENDIENTE' AND registro_proximo_intento <= now()
                            ORDER BY registro_proximo_intento
                            LIMIT :lote
                            FOR UPDATE SKIP LOCKED)
                        RETURNING\s""" + COLUMNAS)
                .param("arriendo", arriendo.toSeconds())
                .param("lote", lote)
                .query(MAPPER)
                .list();
    }

    public void marcarRegistrado(String id, String registroId, String detalle) {
        jdbc.sql("""
                        UPDATE soat SET estado_registro = 'REGISTRADO', registro_id = :registroId,
                            registro_intentos = registro_intentos + 1, registro_proximo_intento = NULL,
                            registro_detalle = :detalle
                        WHERE id = :id AND estado_registro = 'PENDIENTE'""")
                .param("id", id).param("registroId", registroId).param("detalle", detalle)
                .update();
    }

    public void marcarRevisionManual(String id, String detalle) {
        jdbc.sql("""
                        UPDATE soat SET estado_registro = 'REVISION_MANUAL', registro_intentos = registro_intentos + 1,
                            registro_proximo_intento = NULL, registro_detalle = :detalle
                        WHERE id = :id AND estado_registro = 'PENDIENTE'""")
                .param("id", id).param("detalle", detalle)
                .update();
    }

    public void reprogramar(String id, Instant proximoIntento, boolean contarIntento, String detalle) {
        jdbc.sql("""
                        UPDATE soat SET registro_proximo_intento = :proximo,
                            registro_intentos = registro_intentos + :incremento, registro_detalle = :detalle
                        WHERE id = :id AND estado_registro = 'PENDIENTE'""")
                .param("id", id)
                .param("proximo", Timestamp.from(proximoIntento))
                .param("incremento", contarIntento ? 1 : 0)
                .param("detalle", detalle)
                .update();
    }

    private static LocalDate fecha(Date d) {
        return d == null ? null : d.toLocalDate();
    }
}
