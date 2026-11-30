package co.vialtra.soat.dominio;

/** Datos del vehículo que necesitan las reglas (sin datos personales del propietario). */
public record Vehiculo(String placa, ClaseVehiculo clase, Integer cilindraje, int modelo, boolean matriculaCancelada) {
}
