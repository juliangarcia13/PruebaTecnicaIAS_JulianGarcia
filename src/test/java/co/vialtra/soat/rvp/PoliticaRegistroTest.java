package co.vialtra.soat.rvp;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class PoliticaRegistroTest {

    static final Instant EXPEDIDO = Instant.parse("2026-11-30T14:11:44Z");
    // Jitter fijo en 0.5 -> factor 1.0: tiempos deterministas
    final PoliticaRegistro politica = new PoliticaRegistro(Duration.ofHours(24), Duration.ofSeconds(2),
            Duration.ofMinutes(5), () -> 0.5);

    PoliticaRegistro.Decision decidir(ResultadoRvp r, int intentos, Instant ahora) {
        return politica.decidir(r, intentos, EXPEDIDO, ahora);
    }

    @Test
    void registrada_y_duplicada_quedan_registrado_con_el_registro_id() {
        assertThat(decidir(new ResultadoRvp.Registrada("R-1"), 0, EXPEDIDO))
                .isEqualTo(new PoliticaRegistro.Registrar("R-1", null));
        // Caso VS26000431187: el RVP lo registró aunque el cliente no recibió la respuesta
        assertThat(decidir(new ResultadoRvp.Duplicada("R-55120933"), 3, EXPEDIDO))
                .isInstanceOfSatisfying(PoliticaRegistro.Registrar.class,
                        r -> assertThat(r.registroId()).isEqualTo("R-55120933"));
    }

    @Test
    void datos_invalidos_y_superposicion_van_a_revision_manual() {
        assertThat(decidir(new ResultadoRvp.DatosInvalidos("DATOS_INVALIDOS"), 0, EXPEDIDO))
                .isInstanceOf(PoliticaRegistro.RevisionManual.class);
        assertThat(decidir(new ResultadoRvp.Superposicion("PA26000877120", "PAC02", "2027-02-14"), 0, EXPEDIDO))
                .isInstanceOfSatisfying(PoliticaRegistro.RevisionManual.class,
                        m -> assertThat(m.detalle()).contains("PA26000877120", "PAC02"));
    }

    @Test
    void error_incierto_reintenta_con_backoff_exponencial_y_tope() {
        Instant ahora = EXPEDIDO.plusSeconds(10);
        assertThat(decidir(new ResultadoRvp.NoDisponible("HTTP_503"), 0, ahora))
                .isEqualTo(new PoliticaRegistro.Reintentar(ahora.plusSeconds(2), true, "NO_DISPONIBLE HTTP_503"));
        assertThat(((PoliticaRegistro.Reintentar) decidir(new ResultadoRvp.NoDisponible("x"), 3, ahora)).cuando())
                .isEqualTo(ahora.plusSeconds(16));
        assertThat(((PoliticaRegistro.Reintentar) decidir(new ResultadoRvp.NoDisponible("x"), 30, ahora)).cuando())
                .isEqualTo(ahora.plus(Duration.ofMinutes(5)));
    }

    @Test
    void limite_excedido_espera_y_no_cuenta_como_intento() {
        Instant ahora = EXPEDIDO.plusSeconds(10);
        assertThat(decidir(new ResultadoRvp.LimiteExcedido(Duration.ofSeconds(1)), 2, ahora))
                .isEqualTo(new PoliticaRegistro.Reintentar(ahora.plusSeconds(1), false, "LIMITE_EXCEDIDO"));
    }

    @Test
    void plazo_de_24_horas_vencido_va_a_revision_manual() {
        assertThat(decidir(new ResultadoRvp.NoDisponible("HTTP_503"), 40, EXPEDIDO.plus(Duration.ofHours(24))))
                .isInstanceOfSatisfying(PoliticaRegistro.RevisionManual.class,
                        m -> assertThat(m.detalle()).startsWith("PLAZO_VENCIDO"));
    }

    @Test
    void jitter_queda_entre_80_y_120_por_ciento() {
        PoliticaRegistro min = new PoliticaRegistro(Duration.ofHours(24), Duration.ofSeconds(10), Duration.ofMinutes(5), () -> 0.0);
        PoliticaRegistro max = new PoliticaRegistro(Duration.ofHours(24), Duration.ofSeconds(10), Duration.ofMinutes(5), () -> 1.0);
        assertThat(min.backoff(0)).isEqualTo(Duration.ofSeconds(8));
        assertThat(max.backoff(0)).isEqualTo(Duration.ofSeconds(12));
    }
}
