package co.vialtra.soat.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "soat")
public record SoatPropiedades(
        String zonaHoraria,
        String relojFijo,
        String tokensCanal,
        String claveCifrado,
        String claveHmac) {
}
