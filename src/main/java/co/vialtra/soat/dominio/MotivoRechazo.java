package co.vialtra.soat.dominio;

public enum MotivoRechazo {
    /** estado_matricula = CANCELADA. */
    MATRICULA_CANCELADA,
    /** Tiene SOAT vigente de Vialtra y aún no está en la ventana de renovación (fin - 30 días). */
    SOAT_VIGENTE,
    /** fechaInicio anterior a la expedición, o distinta del día siguiente al fin del SOAT vigente. */
    FECHA_INICIO_INVALIDA,
    /** Supuesto S-04: ninguna fila de tarifa aplica (p. ej. vehículo sin cilindraje o año sin tarifa publicada). */
    TARIFA_NO_ENCONTRADA
}
