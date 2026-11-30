package co.vialtra.soat.tarifa;

import co.vialtra.soat.dominio.ClaseVehiculo;
import co.vialtra.soat.dominio.Tarifa;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Las tarifas son pocas filas que cambian una vez al año: se mantienen en memoria y se refrescan cada
 * 5 minutos. Así la cotización (600/min en el pico del portal) no consulta la tabla tarifa en cada llamada.
 */
@Component
public class CacheTarifas {

    private static final Logger log = LoggerFactory.getLogger(CacheTarifas.class);

    private final JdbcClient jdbc;
    private volatile List<Tarifa> tarifas = List.of();

    public CacheTarifas(JdbcClient jdbc) {
        this.jdbc = jdbc;
        refrescar();
    }

    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT5M")
    public void refrescar() {
        tarifas = List.copyOf(jdbc.sql("""
                        SELECT id, anio, clase, cilindraje_desde, cilindraje_hasta,
                               antiguedad_desde, antiguedad_hasta, prima, tasa_registro
                        FROM tarifa ORDER BY id""")
                .query((rs, i) -> new Tarifa(
                        rs.getString("id"),
                        rs.getInt("anio"),
                        ClaseVehiculo.valueOf(rs.getString("clase")),
                        (Integer) rs.getObject("cilindraje_desde"),
                        (Integer) rs.getObject("cilindraje_hasta"),
                        (Integer) rs.getObject("antiguedad_desde"),
                        (Integer) rs.getObject("antiguedad_hasta"),
                        rs.getLong("prima"),
                        rs.getLong("tasa_registro")))
                .list());
        log.info("tarifas.cargadas filas={}", tarifas.size());
    }

    public List<Tarifa> todas() {
        return tarifas;
    }
}
