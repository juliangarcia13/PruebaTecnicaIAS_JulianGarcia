package co.vialtra.soat.dominio;

import java.time.LocalDate;

/**
 * Resultado de aplicar las reglas: lo que devolvería la cotización o quedaría en la expedición.
 * Una liquidación rechazada no tiene vigencia ni año de tarifa y sus valores son 0.
 */
public record Liquidacion(
        boolean expedible,
        MotivoRechazo motivoRechazo,
        LocalDate inicioVigencia,
        LocalDate finVigencia,
        Integer anioTarifa,
        long prima,
        long contribucion,
        long tasaRegistro,
        long total) {

    public static Liquidacion rechazo(MotivoRechazo motivo) {
        return new Liquidacion(false, motivo, null, null, null, 0, 0, 0, 0);
    }

    public static Liquidacion expedible(LocalDate inicio, LocalDate fin, Tarifa tarifa) {
        long contribucion = Montos.contribucion(tarifa.prima());
        long total = Montos.total(tarifa.prima(), contribucion, tarifa.tasaRegistro());
        return new Liquidacion(true, null, inicio, fin, tarifa.anio(),
                tarifa.prima(), contribucion, tarifa.tasaRegistro(), total);
    }

    public String estado() {
        return expedible ? "EXPEDIDO" : "RECHAZADO";
    }
}
