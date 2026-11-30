package co.vialtra.rvpsim;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Configuración del simulador. Mutable a propósito: PUT /sim/configuracion la cambia en caliente. */
@ConfigurationProperties(prefix = "rvpsim")
public class SimuladorPropiedades {

    private String clientId;
    private String clientSecret;
    private long tokenExpiraEnSeg = 900;
    private int limitePorSegundo = 4;
    private long latenciaMinMs = 250;
    private long latenciaMaxMs = 650;
    private double probabilidadLenta = 0.01;
    private long latenciaLentaMs = 8000;
    private double probabilidad503 = 0.03;
    private double probabilidad503TrasRegistrar = 0.02;
    private List<PolizaExistente> polizasExistentes = new ArrayList<>();

    public static class PolizaExistente {
        private String codigoAseguradora;
        private String numeroPoliza;
        private String placa;
        private String claseVehiculo;
        private LocalDate inicioVigencia;
        private LocalDate finVigencia;

        public String getCodigoAseguradora() { return codigoAseguradora; }
        public void setCodigoAseguradora(String v) { codigoAseguradora = v; }
        public String getNumeroPoliza() { return numeroPoliza; }
        public void setNumeroPoliza(String v) { numeroPoliza = v; }
        public String getPlaca() { return placa; }
        public void setPlaca(String v) { placa = v; }
        public String getClaseVehiculo() { return claseVehiculo; }
        public void setClaseVehiculo(String v) { claseVehiculo = v; }
        public LocalDate getInicioVigencia() { return inicioVigencia; }
        public void setInicioVigencia(LocalDate v) { inicioVigencia = v; }
        public LocalDate getFinVigencia() { return finVigencia; }
        public void setFinVigencia(LocalDate v) { finVigencia = v; }
    }

    public String getClientId() { return clientId; }
    public void setClientId(String v) { clientId = v; }
    public String getClientSecret() { return clientSecret; }
    public void setClientSecret(String v) { clientSecret = v; }
    public long getTokenExpiraEnSeg() { return tokenExpiraEnSeg; }
    public void setTokenExpiraEnSeg(long v) { tokenExpiraEnSeg = v; }
    public int getLimitePorSegundo() { return limitePorSegundo; }
    public void setLimitePorSegundo(int v) { limitePorSegundo = v; }
    public long getLatenciaMinMs() { return latenciaMinMs; }
    public void setLatenciaMinMs(long v) { latenciaMinMs = v; }
    public long getLatenciaMaxMs() { return latenciaMaxMs; }
    public void setLatenciaMaxMs(long v) { latenciaMaxMs = v; }
    public double getProbabilidadLenta() { return probabilidadLenta; }
    public void setProbabilidadLenta(double v) { probabilidadLenta = v; }
    public long getLatenciaLentaMs() { return latenciaLentaMs; }
    public void setLatenciaLentaMs(long v) { latenciaLentaMs = v; }
    public double getProbabilidad503() { return probabilidad503; }
    public void setProbabilidad503(double v) { probabilidad503 = v; }
    public double getProbabilidad503TrasRegistrar() { return probabilidad503TrasRegistrar; }
    public void setProbabilidad503TrasRegistrar(double v) { probabilidad503TrasRegistrar = v; }
    public List<PolizaExistente> getPolizasExistentes() { return polizasExistentes; }
    public void setPolizasExistentes(List<PolizaExistente> v) { polizasExistentes = v; }
}
