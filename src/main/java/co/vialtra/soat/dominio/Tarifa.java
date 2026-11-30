package co.vialtra.soat.dominio;

/**
 * Fila de la tabla tarifa. Rangos cerrados en ambos extremos; un extremo nulo no tiene límite.
 */
public record Tarifa(
        String id,
        int anio,
        ClaseVehiculo clase,
        Integer cilindrajeDesde,
        Integer cilindrajeHasta,
        Integer antiguedadDesde,
        Integer antiguedadHasta,
        long prima,
        long tasaRegistro) {

    public boolean aplica(int anio, ClaseVehiculo clase, Integer cilindraje, int antiguedad) {
        return this.anio == anio
                && this.clase == clase
                && cilindraje != null
                && enRango(cilindraje, cilindrajeDesde, cilindrajeHasta)
                && enRango(antiguedad, antiguedadDesde, antiguedadHasta);
    }

    private static boolean enRango(int valor, Integer desde, Integer hasta) {
        return (desde == null || valor >= desde) && (hasta == null || valor <= hasta);
    }
}
