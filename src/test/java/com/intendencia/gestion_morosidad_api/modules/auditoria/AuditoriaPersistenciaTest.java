package com.intendencia.gestion_morosidad_api.modules.auditoria;

import com.intendencia.gestion_morosidad_api.modules.contribuyente.entity.Contribuyente;
import com.intendencia.gestion_morosidad_api.modules.contribuyente.repository.ContribuyenteRepository;
import com.intendencia.gestion_morosidad_api.modules.deuda.entity.Deuda;
import com.intendencia.gestion_morosidad_api.modules.deuda.repository.DeudaRepository;
import com.intendencia.gestion_morosidad_api.modules.padron.entity.Padron;
import com.intendencia.gestion_morosidad_api.modules.padron.repository.PadronRepository;
import com.intendencia.gestion_morosidad_api.modules.segmento.dto.ConfiguracionSegmentoRequest;
import com.intendencia.gestion_morosidad_api.modules.segmento.repository.SegmentoMoraRepository;
import com.intendencia.gestion_morosidad_api.modules.usuario.Rol;
import com.intendencia.gestion_morosidad_api.modules.usuario.Usuario;
import com.intendencia.gestion_morosidad_api.modules.usuario.UsuarioRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "AUDITORIA_TEST_DB_URL", matches = ".+")
@TestPropertySource(locations = "classpath:application.properties")
@SpringBootTest(properties = {"spring.config.name=arranque-aislado", "spring.config.import=",
        "sincronizacion.automatica.habilitada=false", "geopagos.username=", "geopagos.password=",
        "ADMIN_BOOTSTRAP_PASSWORD=clave-administrador-prueba"})
@AutoConfigureMockMvc
class AuditoriaPersistenciaTest {
    private static final String CLAVE = "credencial-ficticia-auditoria";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UsuarioRepository usuarios;
    @Autowired ContribuyenteRepository contribuyentes;
    @Autowired PadronRepository padrones;
    @Autowired DeudaRepository deudas;
    @Autowired SegmentoMoraRepository segmentos;
    @Autowired PasswordEncoder encoder;
    @Autowired JsonMapper json;

    @DynamicPropertySource
    static void base(DynamicPropertyRegistry configuracion) {
        String url = System.getenv("AUDITORIA_TEST_DB_URL");
        assertThat(url).matches("jdbc:postgresql://(localhost|127[.]0[.]0[.]1):[0-9]+/app_test_auditoria[a-z0-9_]*");
        configuracion.add("spring.datasource.url", () -> url);
        configuracion.add("spring.datasource.username", () -> "morosidad");
        configuracion.add("spring.datasource.password", () -> "morosidad-local");
        configuracion.add("jwt.secret", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    private Usuario crearUsuario(Rol... roles) {
        var usuario = new Usuario();
        usuario.setUsername("auditoria-" + UUID.randomUUID());
        usuario.setPassword(encoder.encode(CLAVE));
        usuario.setActivo(true);
        usuario.setRoles(Set.of(roles));
        return usuarios.save(usuario);
    }

    private String iniciarSesion(String username, String password) throws Exception {
        String respuesta = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", username, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + json.readTree(respuesta).path("token").asText();
    }

    private List<Map<String, Object>> auditorias(long id) {
        return jdbc.queryForList("""
                SELECT id, accion, created_at, updated_at,
                       valor_anterior::text AS valor_anterior, nuevo_valor::text AS nuevo_valor
                FROM auditorias WHERE usuario_id = ? ORDER BY id
                """, id);
    }

    @Test
    void registraSesionConsultasExportacionesYCambiosSinGuardarDatosLibres() throws Exception {
        var usuario = crearUsuario(Rol.ANALISTA, Rol.ADMINISTRADOR);
        long id = usuario.getId();
        String token = iniciarSesion(usuario.getUsername(), CLAVE);
        mvc.perform(get("/api/auth/me").header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(get("/api/usuarios/{id}", id).header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(get("/api/deudas/exportar").header("Authorization", token)
                        .param("formato", "CSV").param("origen", "SUCIVE")
                        .param("contribuyente", "Identidad ficticia que no debe aparecer")
                        .param("documento", "0001234").param("clave", "no-registrar"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/deudas/exportar").header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(get("/api/cancelaciones/exportar").header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(get("/api/reportes/cartera/exportar").header("Authorization", token)).andExpect(status().isOk());
        jdbc.update("UPDATE configuracion_sincronizacion SET anio_minimo = NULL WHERE id = 1");
        mvc.perform(put("/api/sincronizaciones/configuracion").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"anioMinimo\":2013}"))
                .andExpect(status().isOk());
        mvc.perform(put("/api/sincronizaciones/configuracion").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"anioMinimo\":3}"))
                .andExpect(status().isBadRequest());
        Long accionId = jdbc.queryForObject(
                "INSERT INTO acciones (nombre, activo) VALUES (?, true) RETURNING id",
                Long.class, "Accion auditoria " + UUID.randomUUID());
        mvc.perform(put("/api/acciones/{id}", accionId).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"activo\":false}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/logout")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/logout").header("Authorization", token)).andExpect(status().isNoContent());

        var filas = auditorias(id);
        assertThat(filas).extracting(f -> (String) f.get("accion")).satisfiesExactly(
                accion -> assertThat(accion).isEqualTo("INICIO_SESION POST /api/auth/login HTTP 200"),
                accion -> assertThat(accion).startsWith("CONSULTA GET /api/usuarios/{id} HTTP 200")
                        .contains("\"id\":\"" + id + "\""),
                accion -> assertThat(accion).startsWith("EXPORTAR_CARTERA GET /api/deudas/exportar HTTP 200 formato=CSV")
                        .contains("\"origen\":\"SUCIVE\"", "\"contribuyente\":\"[aplicado]\"",
                                "\"documento\":\"[aplicado]\"").doesNotContain("clave"),
                accion -> assertThat(accion).isEqualTo("EXPORTAR_CARTERA GET /api/deudas/exportar HTTP 200 formato=XLSX"),
                accion -> assertThat(accion).isEqualTo("EXPORTAR_CANCELACIONES GET /api/cancelaciones/exportar HTTP 200 formato=XLSX"),
                accion -> assertThat(accion).isEqualTo("EXPORTAR_REPORTE_CARTERA GET /api/reportes/cartera/exportar HTTP 200 formato=XLSX"),
                accion -> assertThat(accion).isEqualTo("CONFIGURAR_PERIODO_SINCRONIZACION PUT /api/sincronizaciones/configuracion HTTP 200"),
                accion -> assertThat(accion).startsWith("CAMBIAR_ESTADO_ACCION_GESTION PUT /api/acciones/{id} HTTP 200")
                        .contains("\"id\":\"" + accionId + "\""),
                accion -> assertThat(accion).isEqualTo("CIERRE_SESION POST /api/auth/logout HTTP 204"));
        assertThat(filas).allSatisfy(f -> {
            assertThat(f.get("created_at")).isNotNull();
            assertThat(f.get("updated_at")).isEqualTo(f.get("created_at"));
        });
        assertThat(filas.subList(0, 6)).allSatisfy(f -> {
            assertThat(f.get("valor_anterior")).isNull();
            assertThat(f.get("nuevo_valor")).isNull();
        });
        var cambioPeriodo = filas.get(6);
        assertThat(json.readTree((String) cambioPeriodo.get("valor_anterior")).path("anioMinimo").isNull()).isTrue();
        assertThat(json.readTree((String) cambioPeriodo.get("nuevo_valor")).path("anioMinimo").asInt()).isEqualTo(2013);
        var cambioAccion = filas.get(7);
        assertThat(json.readTree((String) cambioAccion.get("valor_anterior")).path("activo").asBoolean()).isTrue();
        assertThat(json.readTree((String) cambioAccion.get("nuevo_valor")).path("activo").asBoolean(true)).isFalse();
        assertThat(filas.toString()).doesNotContain(CLAVE, token, "Identidad ficticia", "0001234");
    }

    @Test
    void distingueAltaPermisosRestablecimientoYCambioDeContrasenaTemporal() throws Exception {
        var admin = crearUsuario(Rol.ADMINISTRADOR);
        String token = iniciarSesion(admin.getUsername(), CLAVE);
        String username = "nuevo-" + UUID.randomUUID();
        var alta = mvc.perform(post("/api/usuarios").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", username, "password", CLAVE,
                                "roles", Set.of(Rol.NOTIFICADOR)))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        long id = json.readTree(alta.getContentAsString()).path("id").asLong();
        mvc.perform(put("/api/usuarios/{id}", id).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", username, "activo", true,
                                "roles", Set.of(Rol.ANALISTA)))))
                .andExpect(status().isOk());
        var reset = mvc.perform(post("/api/usuarios/{id}/password/reset", id).header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse();
        String temporal = json.readTree(reset.getContentAsString()).path("passwordTemporal").asText();
        String tokenTemporal = iniciarSesion(username, temporal);
        mvc.perform(post("/api/auth/logout").header("Authorization", tokenTemporal)).andExpect(status().isNoContent());
        String tokenCambio = iniciarSesion(username, temporal);
        String nueva = "nueva-credencial-ficticia-auditoria";
        mvc.perform(put("/api/auth/me/password").header("Authorization", tokenCambio).contentType(MediaType.APPLICATION_JSON)
                        .param("origen", temporal)
                        .content(json.writeValueAsString(Map.of("passwordActual", temporal, "passwordNueva", nueva))))
                .andExpect(status().isNoContent());

        var adminFilas = auditorias(admin.getId());
        assertThat(adminFilas).extracting(f -> ((String) f.get("accion")).split(" ")[0])
                .containsExactly("INICIO_SESION", "CREAR_USUARIO", "CAMBIAR_PERMISOS_USUARIO", "RESTABLECER_CONTRASENA");
        assertThat(json.readTree((String) adminFilas.get(1).get("nuevo_valor")).path("usuarioId").asLong()).isEqualTo(id);
        var permisos = adminFilas.get(2);
        assertThat(json.readTree((String) permisos.get("valor_anterior")).path("roles").get(0).asText()).isEqualTo("NOTIFICADOR");
        assertThat(json.readTree((String) permisos.get("nuevo_valor")).path("roles").get(0).asText()).isEqualTo("ANALISTA");
        var usuarioFilas = auditorias(id);
        assertThat(usuarioFilas).extracting(f -> ((String) f.get("accion")).split(" ")[0])
                .containsExactly("INICIO_SESION", "CIERRE_SESION", "INICIO_SESION", "CAMBIAR_CONTRASENA");
        assertThat(adminFilas.toString() + usuarioFilas).doesNotContain(CLAVE, temporal, nueva, token, tokenTemporal, tokenCambio,
                usuarios.findById(id).orElseThrow().getPassword());
    }

    @Test
    void identificaGestionesCapturasYConfiguracionDeMora() throws Exception {
        var operador = crearUsuario(Rol.ADMINISTRADOR, Rol.NOTIFICADOR);
        String token = iniciarSesion(operador.getUsername(), CLAVE);
        var catalogo = segmentos.findAllByOrderByOrdenAsc();
        var segmento = catalogo.getFirst();
        var padron = new Padron();
        padron.setCm("audit-" + UUID.randomUUID());
        padron.setNumeroPadron("90001");
        var contribuyente = new Contribuyente();
        contribuyente.setNombre("Contribuyente ficticio");
        contribuyente.setDocumento(UUID.randomUUID().toString());
        padron.setContribuyente(contribuyentes.save(contribuyente));
        var deuda = new Deuda();
        deuda.setPadron(padrones.save(padron));
        deuda.setImporte(BigDecimal.TEN);
        deuda.setSegmentoMora(segmento);
        long deudaId = deudas.save(deuda).getId();
        Long accionId = jdbc.queryForObject("""
                SELECT accion_id FROM acciones_segmentos WHERE segmento_id = ? ORDER BY accion_id LIMIT 1
                """, Long.class, segmento.getId());
        mvc.perform(post("/api/gestiones").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("deudaId", deudaId, "accionId", accionId,
                                "resultado", "EXITOSA", "observacion", "observacion ficticia privada"))))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/capturas-cartera").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("nombre", "captura ficticia privada", "cuentas",
                                List.of(Map.of("cm", padron.getCm(), "origen", "INTENDENCIA"))))))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/configuraciones-segmento").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("segmentoId", segmento.getId(), "diasDesde", 0, "diasHasta", 20))))
                .andExpect(status().isCreated());
        var rangos = IntStream.range(0, catalogo.size())
                .mapToObj(i -> new ConfiguracionSegmentoRequest(catalogo.get(i).getId(), i * 30,
                        i == catalogo.size() - 1 ? null : (i + 1) * 30 - 1))
                .toList();
        mvc.perform(put("/api/configuraciones-segmento").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("rangos", rangos))))
                .andExpect(status().isOk());

        var filas = auditorias(operador.getId());
        assertThat(filas).extracting(f -> ((String) f.get("accion")).split(" ")[0])
                .containsExactly("INICIO_SESION", "REGISTRAR_GESTION", "CAPTURAR_CARTERA", "CONFIGURAR_RANGO_MORA",
                        "CONFIGURAR_PERIODOS_MORA");
        assertThat(json.readTree((String) filas.get(1).get("nuevo_valor")).path("deudaId").asLong()).isEqualTo(deudaId);
        assertThat(json.readTree((String) filas.get(2).get("nuevo_valor")).path("capturaId").asLong()).isPositive();
        assertThat(json.readTree((String) filas.get(3).get("valor_anterior")).path("segmentoId").asLong()).isEqualTo(segmento.getId());
        assertThat(json.readTree((String) filas.get(3).get("nuevo_valor")).path("diasHasta").asInt()).isEqualTo(20);
        assertThat(json.readTree((String) filas.get(4).get("valor_anterior")).path("rangos").get(0)
                .path("diasHasta").asInt()).isEqualTo(20);
        assertThat(json.readTree((String) filas.get(4).get("nuevo_valor")).path("rangos").get(0)
                .path("diasHasta").asInt()).isEqualTo(29);
        assertThat(filas.toString()).doesNotContain("observacion ficticia privada", "captura ficticia privada", padron.getCm());
    }

    @Test
    void postgresCompletaFechasYActualizaSoloUpdatedAt() {
        var fila = jdbc.queryForMap("""
                INSERT INTO auditorias (usuario_id, accion) VALUES (-1, 'PRUEBA')
                RETURNING id, created_at, updated_at
                """);
        assertThat(fila.get("created_at")).isNotNull().isEqualTo(fila.get("updated_at"));

        var actualizada = jdbc.queryForMap("""
                UPDATE auditorias SET accion = 'PRUEBA ACTUALIZADA', updated_at = TIMESTAMPTZ '2000-01-01 00:00:00+00'
                WHERE id = ? RETURNING created_at, updated_at
                """, fila.get("id"));
        assertThat(actualizada.get("created_at")).isEqualTo(fila.get("created_at"));
        assertThat((Timestamp) actualizada.get("updated_at")).isAfter((Timestamp) fila.get("updated_at"));
    }
}
