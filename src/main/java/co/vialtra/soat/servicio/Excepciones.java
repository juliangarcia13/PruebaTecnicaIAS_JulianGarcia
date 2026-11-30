package co.vialtra.soat.servicio;

public final class Excepciones {

    private Excepciones() {
    }

    public static class PlacaNoEncontrada extends RuntimeException {
        public PlacaNoEncontrada() {
            super("La placa no existe");
        }
    }

    public static class SoatNoEncontrado extends RuntimeException {
        public SoatNoEncontrado() {
            super("El SOAT no existe");
        }
    }

    /** La misma Idempotency-Key llegó con un cuerpo distinto. */
    public static class ConflictoIdempotencia extends RuntimeException {
        public ConflictoIdempotencia() {
            super("La Idempotency-Key ya se usó con otra solicitud");
        }
    }
}
