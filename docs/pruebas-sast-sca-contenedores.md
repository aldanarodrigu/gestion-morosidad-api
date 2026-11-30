# SAST, SCA y análisis de contenedores — 30/11/2026

Ejecutado en local sobre `main` (API `eefa0f2`, frontend `b3a1a26`). El código no salió de la máquina.

## SAST con Semgrep

Reglas `p/default`, `p/owasp-top-ten` y `p/secrets`, sin métricas. Se excluyeron `node_modules`, `target` y `dist`.

| Repo | Hallazgo | Archivo | Evaluación |
|---|---|---|---|
| API y frontend | Acciones de GitHub con etiqueta mutable (`@v4`) | `.github/workflows/ci.yml` | Baja. Solo afecta al CI. Se puede fijar cada acción a un commit. |
| API | URL dinámica con `urllib` | `scripts/test_despliegue_prod.py` | Falso positivo: es un script de prueba que solo consulta `127.0.0.1`. No va en la imagen. |
| Frontend | `proxy_set_header Host $host` | `nginx/default.conf.template` | Baja. El sistema solo se usa en la red interna y la API no arma URLs con el Host. |

No se encontraron inyecciones SQL, XSS, secretos en el código ni criptografía débil.

## SCA

| Componente | Herramienta | Resultado |
|---|---|---|
| Backend (Maven) | Trivy `fs` | 0 vulnerabilidades. Los avisos de Tomcat y Jackson del 29/11 quedaron resueltos con la actualización. |
| Frontend, producción | `npm audit --omit=dev` | 0 |
| Frontend, árbol completo | `npm audit` | 5 moderadas en la cadena de `@vue/test-utils` y `js-beautify`. Son dependencias de prueba y no van en la imagen. |

## Configuración de contenedores (Trivy `misconfig`)

| Hallazgo | Archivo | Evaluación |
|---|---|---|
| DS-0002, la imagen corre como root | `Dockerfile` del frontend | Falso positivo: la imagen final es `nginx-unprivileged`, que corre sin root. Trivy no lo deduce porque no hay una línea `USER`. |
| DS-0026, sin `HEALTHCHECK` | `Dockerfile` de API y frontend | Baja. El chequeo de salud está definido en `docker-compose.yml`. |

## Escaneo de imágenes

Las imágenes de la API y del frontend se construyeron, pero el escaneo con `trivy image` no se completó: Docker Desktop se quedó sin espacio en disco. Queda pendiente repetirlo:

```bash
trivy image morosidad-api:scan
trivy image morosidad-frontend:scan
```
