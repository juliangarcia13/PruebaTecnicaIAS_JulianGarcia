package co.vialtra.rvpsim;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Simulador local del Registro Vehicular de Pólizas (Conecta Tránsito). Proceso independiente del servicio,
 * empaquetado en el mismo jar: java -Dloader.main=co.vialtra.rvpsim.RvpSimuladorApplication -jar soat-service.jar
 * Configuración en rvpsim.yml (latencia, errores, límite, pólizas de otras aseguradoras); se puede cambiar en
 * caliente con PUT /sim/configuracion.
 */
@SpringBootApplication(exclude = {DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class})
@ConfigurationPropertiesScan
public class RvpSimuladorApplication {

    public static void main(String[] args) {
        new SpringApplicationBuilder(RvpSimuladorApplication.class)
                .properties("spring.config.name=rvpsim")
                .run(args);
    }
}
