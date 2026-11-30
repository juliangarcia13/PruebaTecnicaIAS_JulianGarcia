package co.vialtra.soat.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/**
 * La fecha de expedición es la fecha en hora de Colombia en que llega la solicitud.
 * El reloj es un bean para poder controlarlo en pruebas (soat.reloj-fijo).
 */
@Configuration
public class RelojConfig {

    @Bean
    public Clock reloj(SoatPropiedades propiedades) {
        ZoneId zona = ZoneId.of(propiedades.zonaHoraria());
        if (propiedades.relojFijo() != null && !propiedades.relojFijo().isBlank()) {
            return Clock.fixed(OffsetDateTime.parse(propiedades.relojFijo()).toInstant(), zona);
        }
        return Clock.system(zona);
    }
}
