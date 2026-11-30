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

## Escaneo de imágenes (Trivy `image`)

Reemplaza a AWS Inspector, que no aplica porque el sistema no corre en AWS. Se construyeron las imágenes de producción desde los `Dockerfile` y se escanearon con `trivy image`.

| Imagen | Primer escaneo | Corrección | Segundo escaneo |
|---|---|---|---|
| API (`eclipse-temurin:21-jre-alpine`, Alpine 3.24.4) | 4 medias: `libexpat` y `zlib` | `apk upgrade` en la etapa final | 0 |
| Frontend (`nginx-unprivileged:alpine`, Alpine 3.24.2) | 1 crítica, 19 altas, 16 medias y 51 bajas: `brotli`, `curl`, `libexpat`, `libxml2`, `libxslt`, `musl`, `openssl` y `zlib` | `apk upgrade` como root y vuelta al usuario 101 | 0 |

Todas las vulnerabilidades eran de paquetes del sistema base y tenían versión corregida. Las librerías Java del jar no tenían vulnerabilidades.

Después de la corrección se verificó que los contenedores siguen corriendo sin root (nginx con el usuario 101 y la API con `app`) y que el frontend responde 200.

Como el parche se aplica al construir, cada despliegue con `docker compose up -d --build` incorpora las actualizaciones del sistema base que haya en ese momento. Conviene repetir el escaneo antes de cada entrega.
