package co.vialtra.soat.servicio;

import java.time.LocalDate;

/** Datos ya validados de una solicitud de expedición. */
public record SolicitudExpedicion(
        String placa,
        LocalDate fechaInicio,
        String tipoDocumento,
        String documento,
        String nombre,
        String celular,
        String correo) {

    /** Forma canónica para el hash de idempotencia (misma clave + otro cuerpo = error). */
    String canonica() {
        return String.join("|", placa, String.valueOf(fechaInicio), tipoDocumento, documento, nombre, celular, correo);
    }

    /** Evita que un log accidental del objeto exponga datos personales. */
    @Override
    public String toString() {
        return "SolicitudExpedicion[placa=" + placa + ", fechaInicio=" + fechaInicio + ", tomador=***]";
    }
}
