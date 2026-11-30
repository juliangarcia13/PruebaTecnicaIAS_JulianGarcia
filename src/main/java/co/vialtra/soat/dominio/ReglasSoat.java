package co.vialtra.soat.dominio;

import java.time.LocalDate;
import java.time.Month;
import java.util.List;
import java.util.Optional;

/**
 * Reglas de la sección 4.3. Función pura: no consulta base de datos, reloj ni sistemas externos,
 * por eso la cotización y la expedición usan exactamente el mismo código.
 */
public final class ReglasSoat {

    static final int DIAS_RENOVACION_ANTICIPADA = 30;

    private ReglasSoat() {
    }

    /**
     * @param vehiculo          vehículo a asegurar
     * @param finVigenciaActual fin_vigencia del SOAT EXPEDIDO más reciente de Vialtra para la placa (si existe)
     * @param tarifas           tarifas disponibles (todas; se filtran aquí)
     * @param fechaExpedicion   fecha de hoy en hora de Colombia
     * @param fechaInicio       fecha de inicio pedida por el canal (opcional)
     */
    public static Liquidacion liquidar(Vehiculo vehiculo,
                                       Optional<LocalDate> finVigenciaActual,
                                       List<Tarifa> tarifas,
                                       LocalDate fechaExpedicion,
                                       Optional<LocalDate> fechaInicio) {
        if (vehiculo.matriculaCancelada()) {
            return Liquidacion.rechazo(MotivoRechazo.MATRICULA_CANCELADA);
        }

        // SOAT vigente de Vialtra: EXPEDIDO y fin_vigencia >= fecha de expedición
        Optional<LocalDate> finVigente = finVigenciaActual.filter(fin -> !fin.isBefore(fechaExpedicion));

        LocalDate inicio;
        if (finVigente.isPresent()) {
            LocalDate fin = finVigente.get();
            if (fechaExpedicion.isBefore(fin.minusDays(DIAS_RENOVACION_ANTICIPADA))) {
                return Liquidacion.rechazo(MotivoRechazo.SOAT_VIGENTE);
            }
            inicio = fin.plusDays(1);
            if (fechaInicio.isPresent() && !fechaInicio.get().equals(inicio)) {
                return Liquidacion.rechazo(MotivoRechazo.FECHA_INICIO_INVALIDA);
            }
        } else {
            inicio = fechaInicio.orElse(fechaExpedicion);
            if (inicio.isBefore(fechaExpedicion)) {
                return Liquidacion.rechazo(MotivoRechazo.FECHA_INICIO_INVALIDA);
            }
        }

        int antiguedad = Math.max(0, inicio.getYear() - vehiculo.modelo());
        Optional<Tarifa> tarifa = tarifas.stream()
                .filter(t -> t.aplica(inicio.getYear(), vehiculo.clase(), vehiculo.cilindraje(), antiguedad))
                .findFirst();
        if (tarifa.isEmpty()) {
            return Liquidacion.rechazo(MotivoRechazo.TARIFA_NO_ENCONTRADA);
        }
        return Liquidacion.expedible(inicio, finVigencia(inicio), tarifa.get());
    }

    /**
     * Inicio más un año menos un día, ambas fechas incluidas.
     * Supuesto S-05: si el inicio es 29 de febrero, el aniversario es el 1 de marzo y el fin es el 28 de febrero.
     */
    public static LocalDate finVigencia(LocalDate inicio) {
        if (inicio.getMonth() == Month.FEBRUARY && inicio.getDayOfMonth() == 29) {
            return LocalDate.of(inicio.getYear() + 1, Month.FEBRUARY, 28);
        }
        return inicio.plusYears(1).minusDays(1);
    }
}
