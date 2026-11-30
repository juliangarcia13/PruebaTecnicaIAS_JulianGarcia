package co.vialtra.soat.rvp;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Limitador global compartido por las 3 instancias (soat-legacy no tenía ninguno y cada instancia
 * llamaba al RVP por su cuenta: al escalar de 3 a 6 instancias el exceso pasó de 26/s a 40/s).
 *
 * Espaciado mínimo entre permisos = 1 / límite, medido con el reloj de PostgreSQL y serializado por el
 * bloqueo de la única fila. Con 3/s el espaciado es de 333 ms: en cualquier ventana deslizante de 1 s hay
 * como máximo 4 llamadas, el tope del RVP, sin importar cómo mida él su ventana.
 */
@Component
public class LimitadorRvpPostgres implements LimitadorRvp {

    private final JdbcClient jdbc;
    private final double intervaloSegundos;

    public LimitadorRvpPostgres(JdbcClient jdbc, RvpPropiedades propiedades) {
        this.jdbc = jdbc;
        this.intervaloSegundos = 1.0 / propiedades.limitePorSegundo();
    }

    @Override
    public boolean intentarAdquirir() {
        return jdbc.sql("""
                        UPDATE rvp_limite SET ultimo_permiso = clock_timestamp()
                        WHERE id = 1 AND ultimo_permiso <= clock_timestamp() - make_interval(secs => :intervalo)""")
                .param("intervalo", intervaloSegundos)
                .update() == 1;
    }
}
