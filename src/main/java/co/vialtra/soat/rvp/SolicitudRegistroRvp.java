package co.vialtra.soat.rvp;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDate;

/**
 * Cuerpo de POST /rvp/v1/polizas: EXACTAMENTE los campos del contrato (sección 4.2).
 * Nombre, celular y correo del tomador no viajan al RVP (Ley 1581: solo lo necesario).
 */
public record SolicitudRegistroRvp(
        String codigoAseguradora,
        String numeroPoliza,
        String placa,
        String claseVehiculo,
        // Formato del contrato fijado aquí: no depende de la configuración global de Jackson
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate inicioVigencia,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate finVigencia,
        String tipoDocumentoTomador,
        String documentoTomador,
        long valorPrima) {

    @Override
    public String toString() {
        return "SolicitudRegistroRvp[numeroPoliza=" + numeroPoliza + ", placa=" + placa + ", documentoTomador=***]";
    }
}
