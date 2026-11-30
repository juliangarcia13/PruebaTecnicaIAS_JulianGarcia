package co.vialtra.soat.persistencia;

import co.vialtra.soat.dominio.ClaseVehiculo;
import co.vialtra.soat.dominio.Vehiculo;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class VehiculoRepositorio {

    // Solo las columnas que usan las reglas: no se leen datos personales del propietario
    private static final String COLUMNAS = "placa, clase, cilindraje, modelo, estado_matricula";

    private static final RowMapper<Vehiculo> MAPPER = (rs, i) -> new Vehiculo(
            rs.getString("placa"),
            ClaseVehiculo.valueOf(rs.getString("clase")),
            (Integer) rs.getObject("cilindraje"),
            rs.getInt("modelo"),
            "CANCELADA".equals(rs.getString("estado_matricula")));

    private final JdbcClient jdbc;

    public VehiculoRepositorio(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Vehiculo> buscar(String placa) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM vehiculo WHERE placa = ?")
                .param(placa).query(MAPPER).optional();
    }

    /**
     * Bloquea la fila del vehículo hasta el fin de la transacción: dos expediciones simultáneas de la misma
     * placa (con distinta Idempotency-Key) se serializan y la segunda ve el SOAT de la primera.
     */
    public Optional<Vehiculo> bloquear(String placa) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM vehiculo WHERE placa = ? FOR UPDATE")
                .param(placa).query(MAPPER).optional();
    }
}
