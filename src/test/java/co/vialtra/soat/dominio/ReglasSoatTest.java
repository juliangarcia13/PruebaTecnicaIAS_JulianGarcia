package co.vialtra.soat.dominio;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static co.vialtra.soat.dominio.ClaseVehiculo.AUTOMOVIL;
import static co.vialtra.soat.dominio.ClaseVehiculo.MOTO;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pruebas de las reglas de la sección 4.3 con los datos semilla de la sección 4.1
 * y la fecha de expedición controlada (no se usa el reloj del sistema).
 */
class ReglasSoatTest {

    /** Tabla tarifa de la sección 4.1. */
    static final List<Tarifa> TARIFAS = List.of(
            new Tarifa("TF-26-1", 2026, MOTO, 0, 199, 0, null, 312_400, 1_900),
            new Tarifa("TF-26-2", 2026, MOTO, 200, null, 0, null, 498_600, 1_900),
            new Tarifa("TF-26-3", 2026, AUTOMOVIL, 0, 1499, 0, 9, 426_800, 1_900),
            new Tarifa("TF-26-4", 2026, AUTOMOVIL, 0, 1499, 10, null, 518_200, 1_900),
            new Tarifa("TF-26-5", 2026, AUTOMOVIL, 1500, null, 0, null, 612_400, 1_900),
            new Tarifa("TF-27-1", 2027, MOTO, 0, 199, 0, null, 331_200, 2_000),
            new Tarifa("TF-27-2", 2027, MOTO, 200, null, 0, null, 528_500, 2_000),
            new Tarifa("TF-27-3", 2027, AUTOMOVIL, 0, 1499, 0, 9, 452_400, 2_000),
            new Tarifa("TF-27-4", 2027, AUTOMOVIL, 0, 1499, 10, null, 549_300, 2_000),
            new Tarifa("TF-27-5", 2027, AUTOMOVIL, 1500, null, 0, null, 649_100, 2_000));

    /** Tabla vehiculo de la sección 4.1. */
    static final Vehiculo JRT482 = new Vehiculo("JRT482", AUTOMOVIL, 1398, 2017, false);
    static final Vehiculo KDM93F = new Vehiculo("KDM93F", MOTO, 160, 2022, false);
    static final Vehiculo GBX730 = new Vehiculo("GBX730", AUTOMOVIL, 1598, 2015, false);
    static final Vehiculo HQN215 = new Vehiculo("HQN215", AUTOMOVIL, 1998, 2024, false);
    static final Vehiculo NWK604 = new Vehiculo("NWK604", AUTOMOVIL, 1199, 2027, false);
    static final Vehiculo EVL118 = new Vehiculo("EVL118", AUTOMOVIL, null, 2025, false);
    static final Vehiculo RPS771 = new Vehiculo("RPS771", MOTO, 125, 2012, true);

    /** fin_vigencia de los SOAT semilla (tabla soat de la sección 4.1). */
    static final Optional<LocalDate> FIN_SO_0001_KDM93F = Optional.of(LocalDate.parse("2026-10-31"));
    static final Optional<LocalDate> FIN_SO_0002_JRT482 = Optional.of(LocalDate.parse("2027-01-09"));
    static final Optional<LocalDate> FIN_SO_0003_GBX730 = Optional.of(LocalDate.parse("2027-06-30"));

    static final LocalDate HOY = LocalDate.parse("2026-11-30");

    static Liquidacion liquidar(Vehiculo v, Optional<LocalDate> finActual, LocalDate expedicion, String fechaInicio) {
        return ReglasSoat.liquidar(v, finActual, TARIFAS, expedicion,
                Optional.ofNullable(fechaInicio).map(LocalDate::parse));
    }

    static void assertRechazo(Liquidacion l, MotivoRechazo motivo) {
        assertThat(l.expedible()).isFalse();
        assertThat(l.estado()).isEqualTo("RECHAZADO");
        assertThat(l.motivoRechazo()).isEqualTo(motivo);
        assertThat(l.inicioVigencia()).isNull();
        assertThat(l.finVigencia()).isNull();
        assertThat(l.anioTarifa()).isNull();
        assertThat(l.prima()).isZero();
        assertThat(l.contribucion()).isZero();
        assertThat(l.tasaRegistro()).isZero();
        assertThat(l.total()).isZero();
    }

    static void assertExpide(Liquidacion l, String inicio, String fin, int anio,
                             long prima, long contribucion, long tasa, long total) {
        assertThat(l.expedible()).isTrue();
        assertThat(l.estado()).isEqualTo("EXPEDIDO");
        assertThat(l.motivoRechazo()).isNull();
        assertThat(l.inicioVigencia()).isEqualTo(inicio);
        assertThat(l.finVigencia()).isEqualTo(fin);
        assertThat(l.anioTarifa()).isEqualTo(anio);
        assertThat(l.prima()).isEqualTo(prima);
        assertThat(l.contribucion()).isEqualTo(contribucion);
        assertThat(l.tasaRegistro()).isEqualTo(tasa);
        assertThat(l.total()).isEqualTo(total);
    }

    @Nested
    @DisplayName("Reproduce los SOAT semilla")
    class SoatSemilla {
        @Test
        void so0002_jrt482_antiguedad_9_usa_TF_26_3() {
            assertExpide(liquidar(JRT482, Optional.empty(), LocalDate.parse("2026-01-08"), "2026-01-10"),
                    "2026-01-10", "2027-01-09", 2026, 426_800, 213_400, 1_900, 642_100);
        }

        @Test
        void so0003_gbx730_mas_de_1500cc_usa_TF_26_5() {
            assertExpide(liquidar(GBX730, Optional.empty(), LocalDate.parse("2026-06-24"), "2026-07-01"),
                    "2026-07-01", "2027-06-30", 2026, 612_400, 306_200, 1_900, 920_500);
        }
    }

    @Nested
    @DisplayName("Rechazos")
    class Rechazos {
        @Test
        void matricula_cancelada_rps771() {
            assertRechazo(liquidar(RPS771, Optional.empty(), HOY, null), MotivoRechazo.MATRICULA_CANCELADA);
        }

        @Test
        void soat_vigente_fuera_de_ventana_gbx730() {
            assertRechazo(liquidar(GBX730, FIN_SO_0003_GBX730, HOY, null), MotivoRechazo.SOAT_VIGENTE);
        }

        @Test
        void soat_vigente_un_dia_antes_de_la_ventana_jrt482() {
            // fin 2027-01-09 - 30 días = 2026-12-10: el 2026-12-09 todavía se rechaza
            assertRechazo(liquidar(JRT482, FIN_SO_0002_JRT482, LocalDate.parse("2026-12-09"), null),
                    MotivoRechazo.SOAT_VIGENTE);
            assertRechazo(liquidar(JRT482, FIN_SO_0002_JRT482, HOY, null), MotivoRechazo.SOAT_VIGENTE);
        }

        @Test
        void fecha_inicio_distinta_al_dia_siguiente_del_vigente() {
            assertRechazo(liquidar(JRT482, FIN_SO_0002_JRT482, LocalDate.parse("2026-12-10"), "2027-01-11"),
                    MotivoRechazo.FECHA_INICIO_INVALIDA);
        }

        @Test
        void fecha_inicio_anterior_a_la_expedicion() {
            assertRechazo(liquidar(KDM93F, FIN_SO_0001_KDM93F, HOY, "2026-11-29"),
                    MotivoRechazo.FECHA_INICIO_INVALIDA);
        }

        @Test
        void sin_cilindraje_no_tiene_tarifa_evl118() {
            assertRechazo(liquidar(EVL118, Optional.empty(), HOY, null), MotivoRechazo.TARIFA_NO_ENCONTRADA);
        }

        @Test
        void anio_sin_tarifa_publicada() {
            assertRechazo(liquidar(KDM93F, Optional.empty(), HOY, "2028-01-05"), MotivoRechazo.TARIFA_NO_ENCONTRADA);
        }

        @Test
        void matricula_cancelada_tiene_prioridad_sobre_fecha_invalida() {
            assertRechazo(liquidar(RPS771, Optional.empty(), HOY, "2020-01-01"), MotivoRechazo.MATRICULA_CANCELADA);
        }
    }

    @Nested
    @DisplayName("Expediciones")
    class Expediciones {
        @Test
        void soat_vencido_no_es_vigente_e_inicia_hoy_kdm93f() {
            assertExpide(liquidar(KDM93F, FIN_SO_0001_KDM93F, HOY, null),
                    "2026-11-30", "2027-11-29", 2026, 312_400, 156_200, 1_900, 470_500);
        }

        @Test
        void soat_que_vence_hoy_sigue_vigente_y_renueva_desde_manana() {
            Liquidacion l = liquidar(KDM93F, Optional.of(HOY), HOY, null);
            assertExpide(l, "2026-12-01", "2027-11-30", 2026, 312_400, 156_200, 1_900, 470_500);
        }

        @Test
        void renovacion_anticipada_jrt482_cruza_a_tarifa_2027_y_antiguedad_10() {
            // Primer día de la ventana: 2026-12-10. Inicio 2027-01-10 -> tarifa 2027, antigüedad 2027-2017 = 10 -> TF-27-4
            // 549.300 + 274.650 + 2.000 = 825.950 -> 826.000 (la mitad sube)
            assertExpide(liquidar(JRT482, FIN_SO_0002_JRT482, LocalDate.parse("2026-12-10"), null),
                    "2027-01-10", "2028-01-09", 2027, 549_300, 274_650, 2_000, 826_000);
        }

        @Test
        void renovacion_anticipada_acepta_fecha_inicio_igual_al_dia_siguiente() {
            assertExpide(liquidar(JRT482, FIN_SO_0002_JRT482, LocalDate.parse("2027-01-09"), "2027-01-10"),
                    "2027-01-10", "2028-01-09", 2027, 549_300, 274_650, 2_000, 826_000);
        }

        @Test
        void hqn215_sin_soat_de_vialtra_se_expide_localmente() {
            // El SOAT de otra aseguradora (PAC02) solo lo conoce el RVP: se resuelve en el registro (D-07)
            assertExpide(liquidar(HQN215, Optional.empty(), HOY, null),
                    "2026-11-30", "2027-11-29", 2026, 612_400, 306_200, 1_900, 920_500);
        }

        @Test
        void modelo_posterior_al_anio_de_inicio_tiene_antiguedad_0_nwk604() {
            assertExpide(liquidar(NWK604, Optional.empty(), HOY, null),
                    "2026-11-30", "2027-11-29", 2026, 426_800, 213_400, 1_900, 642_100);
        }

        @Test
        void fecha_inicio_futura_usa_la_tarifa_del_anio_de_inicio() {
            // 452.400 + 226.200 + 2.000 = 680.600
            assertExpide(liquidar(NWK604, Optional.empty(), HOY, "2027-01-15"),
                    "2027-01-15", "2028-01-14", 2027, 452_400, 226_200, 2_000, 680_600);
        }

        @Test
        void moto_de_200cc_o_mas_usa_TF_26_2() {
            Vehiculo moto = new Vehiculo("ABC12D", MOTO, 200, 2020, false);
            assertExpide(liquidar(moto, Optional.empty(), HOY, null),
                    "2026-11-30", "2027-11-29", 2026, 498_600, 249_300, 1_900, 749_800);
        }
    }

    @Nested
    @DisplayName("Vigencia")
    class Vigencia {
        @Test
        void un_anio_menos_un_dia() {
            assertThat(ReglasSoat.finVigencia(LocalDate.parse("2026-11-30"))).isEqualTo("2027-11-29");
            assertThat(ReglasSoat.finVigencia(LocalDate.parse("2027-01-01"))).isEqualTo("2027-12-31");
        }

        @Test
        void cruza_el_29_de_febrero() {
            assertThat(ReglasSoat.finVigencia(LocalDate.parse("2027-03-01"))).isEqualTo("2028-02-29");
        }

        @Test
        void inicia_el_29_de_febrero() {
            assertThat(ReglasSoat.finVigencia(LocalDate.parse("2028-02-29"))).isEqualTo("2029-02-28");
        }
    }

    @Nested
    @DisplayName("Montos")
    class MontosTest {
        @Test
        void contribucion_redondea_al_peso_la_mitad_sube() {
            assertThat(Montos.contribucion(312_400)).isEqualTo(156_200);
            assertThat(Montos.contribucion(312_401)).isEqualTo(156_201);
        }

        @Test
        void total_redondea_a_la_centena_la_mitad_sube() {
            assertThat(Montos.total(549_300, 274_650, 2_000)).isEqualTo(826_000); // 825.950
            assertThat(Montos.total(549_300, 274_649, 2_000)).isEqualTo(825_900); // 825.949
            assertThat(Montos.total(294_800, 147_400, 1_800)).isEqualTo(444_000); // SO-0001
        }
    }
}
