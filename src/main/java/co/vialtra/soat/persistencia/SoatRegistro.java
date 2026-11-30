package co.vialtra.soat.persistencia;

import java.time.Instant;
import java.time.LocalDate;

/** Fila de la tabla soat (los campos sensibles van cifrados). */
public record SoatRegistro(
        String id,
        String numero,
        String placa,
        String tipoDocumento,
        String documentoCifrado,
        String tomador,
        String celularCifrado,
        String correo,
        LocalDate fechaExpedicion,
        LocalDate inicioVigencia,
        LocalDate finVigencia,
        Integer anioTarifa,
        long prima,
        long contribucion,
        long tasaRegistro,
        long total,
        String estado,
        String motivoRechazo,
        String estadoRegistro,
        String registroId,
        int registroIntentos,
        String registroDetalle,
        String canal,
        Instant creadoEn) {
}
