package co.vialtra.soat.semilla;

import co.vialtra.soat.seguridad.CifradorDatos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.LocalDate;

/**
 * Datos semilla de la sección 4.1 (vehiculo y soat). Se cargan desde Java y no desde Flyway porque los
 * documentos deben quedar cifrados con la clave del entorno. Es idempotente (ON CONFLICT DO NOTHING):
 * las 3 instancias pueden arrancar a la vez. Las tarifas están en la migración V2.
 */
@Component
@ConditionalOnProperty(name = "soat.semilla.habilitada", havingValue = "true")
public class CargadorSemilla implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CargadorSemilla.class);

    private final JdbcClient jdbc;
    private final CifradorDatos cifrador;

    public CargadorSemilla(JdbcClient jdbc, CifradorDatos cifrador) {
        this.jdbc = jdbc;
        this.cifrador = cifrador;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        vehiculo("JRT482", "AUTOMOVIL", 1398, 2017, "GASOLINA", "María Fernanda Pineda Salas", "CC", "1020447812", "ACTIVA");
        vehiculo("KDM93F", "MOTO", 160, 2022, "GASOLINA", "Yeison Andrés Mosquera Lara", "CC", "1094338120", "ACTIVA");
        vehiculo("GBX730", "AUTOMOVIL", 1598, 2015, "DIESEL", "Luis Alberto Cárdenas Ruiz", "CC", "79655231", "ACTIVA");
        vehiculo("HQN215", "AUTOMOVIL", 1998, 2024, "GASOLINA", "Leasing Cordillera S.A.", "NIT", "900771204", "ACTIVA");
        vehiculo("NWK604", "AUTOMOVIL", 1199, 2027, "GASOLINA", "Sandra Milena Ospina Gil", "CC", "43922610", "ACTIVA");
        vehiculo("EVL118", "AUTOMOVIL", null, 2025, "ELECTRICO", "Tomás Esteban Arango Mejía", "CC", "1152708934", "ACTIVA");
        vehiculo("RPS771", "MOTO", 125, 2012, "GASOLINA", "Wilmar Antonio Reyes Pabón", "CC", "1065881437", "CANCELADA");

        soat("SO-0001", "VS25000310442", "KDM93F", "CC", "1094338120", "Yeison Andrés Mosquera Lara",
                "2025-10-28", "2025-11-01", "2026-10-31", 2025, 294_800, 147_400, 1_800, 444_000);
        soat("SO-0002", "VS26000002917", "JRT482", "CC", "1020447812", "María Fernanda Pineda Salas",
                "2026-01-08", "2026-01-10", "2027-01-09", 2026, 426_800, 213_400, 1_900, 642_100);
        soat("SO-0003", "VS26000214876", "GBX730", "CC", "79655231", "Luis Alberto Cárdenas Ruiz",
                "2026-06-24", "2026-07-01", "2027-06-30", 2026, 612_400, 306_200, 1_900, 920_500);

        // El consecutivo continúa desde el mayor número existente de cada año
        jdbc.sql("""
                INSERT INTO consecutivo_soat (anio, ultimo)
                SELECT 2000 + CAST(substr(numero, 3, 2) AS INT), MAX(CAST(substr(numero, 5) AS BIGINT))
                FROM soat WHERE numero IS NOT NULL GROUP BY 1
                ON CONFLICT (anio) DO UPDATE SET ultimo = GREATEST(consecutivo_soat.ultimo, EXCLUDED.ultimo)""")
                .update();
        log.info("semilla.cargada vehiculos=7 soat=3");
    }

    private void vehiculo(String placa, String clase, Integer cilindraje, int modelo, String combustible,
                          String propietario, String tipoDoc, String documento, String estado) {
        jdbc.sql("""
                        INSERT INTO vehiculo (placa, clase, cilindraje, modelo, combustible, propietario, tipo_doc,
                            documento_cifrado, estado_matricula)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (placa) DO NOTHING""")
                .params(placa, clase, cilindraje, modelo, combustible, propietario, tipoDoc,
                        cifrador.cifrar(documento), estado)
                .update();
    }

    private void soat(String id, String numero, String placa, String tipoDoc, String documento, String tomador,
                      String expedicion, String inicio, String fin, int anio,
                      long prima, long contribucion, long tasa, long total) {
        jdbc.sql("""
                        INSERT INTO soat (id, numero, placa, tipo_doc, documento_cifrado, tomador, fecha_expedicion,
                            inicio_vigencia, fin_vigencia, anio_tarifa, prima, contribucion, tasa_registro, total,
                            estado, estado_registro, canal, creado_en)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'EXPEDIDO', 'REGISTRADO', 'LEGADO', ?)
                        ON CONFLICT (id) DO NOTHING""")
                .params(id, numero, placa, tipoDoc, cifrador.cifrar(documento), tomador,
                        Date.valueOf(expedicion), Date.valueOf(inicio), Date.valueOf(fin), anio,
                        prima, contribucion, tasa, total, Date.valueOf(LocalDate.parse(expedicion)))
                .update();
    }
}
