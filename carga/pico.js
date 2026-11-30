// Prueba de carga ligera del pico combinado (sección 6):
//  - cotizaciones: 600/min (10/s) desde hasta 30 conexiones en paralelo, como el portal de Leasing Cordillera
//  - expediciones: 120/min (2/s), pico de fin de mes
// Umbrales: p95 cotización <= 300 ms, p95 expedición <= 800 ms, errores < 1 %.
import http from 'k6/http';
import { check } from 'k6';

function uuidv4() {
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === 'x' ? r : (r & 0x3) | 0x8).toString(16);
  });
}

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const TOKEN_PORTAL = __ENV.TOKEN_PORTAL;
const TOKEN_ESTACIONES = __ENV.TOKEN_ESTACIONES;
const DURACION = __ENV.DURACION || '2m';
const PLACAS = ['JRT482', 'KDM93F', 'GBX730', 'HQN215', 'NWK604', 'EVL118', 'RPS771'];

export const options = {
  scenarios: {
    cotizaciones: {
      executor: 'constant-arrival-rate', exec: 'cotizar',
      rate: 600, timeUnit: '1m', duration: DURACION, preAllocatedVUs: 30, maxVUs: 60,
    },
    expediciones: {
      executor: 'constant-arrival-rate', exec: 'expedir',
      rate: 120, timeUnit: '1m', duration: DURACION, preAllocatedVUs: 10, maxVUs: 30,
    },
  },
  thresholds: {
    'http_req_duration{scenario:cotizaciones}': ['p(95)<300'],
    'http_req_duration{scenario:expediciones}': ['p(95)<800'],
    'http_req_failed': ['rate<0.01'],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

export function cotizar() {
  const placa = PLACAS[Math.floor(Math.random() * PLACAS.length)];
  const r = http.get(`${BASE}/vehiculos/${placa}/cotizacion-soat`, {
    headers: { Authorization: `Bearer ${TOKEN_PORTAL}` }, timeout: '4s',
  });
  check(r, { 'cotización 200': (x) => x.status === 200 });
}

export function expedir() {
  const placa = PLACAS[Math.floor(Math.random() * PLACAS.length)];
  const cuerpo = JSON.stringify({
    placa,
    tomador: { tipoDocumento: 'CC', documento: '1000000001', nombre: 'Tomador Carga',
      celular: '3000000001', correo: 'carga@ejemplo.com' },
  });
  const r = http.post(`${BASE}/soat`, cuerpo, {
    headers: { Authorization: `Bearer ${TOKEN_ESTACIONES}`, 'Idempotency-Key': uuidv4(),
      'Content-Type': 'application/json' }, timeout: '4s',
  });
  check(r, { 'expedición 201': (x) => x.status === 201 });
}
