package com.intendencia.gestion_morosidad_api.modules.reporte;

import com.intendencia.gestion_morosidad_api.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.List;
import java.time.LocalDate;
import com.intendencia.gestion_morosidad_api.modules.gestion.ResultadoGestion;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@WebMvcTest(ReporteController.class)
@Import(SecurityConfig.class)
class ReporteControllerTest {
 @Autowired MockMvc mvc;
 @MockitoBean ReporteService service;
 @MockitoBean JwtDecoder decoder;
 @MockitoBean JwtAuthenticationConverter converter;
 @ParameterizedTest @ValueSource(strings={"ADMINISTRADOR","NOTIFICADOR","ANALISTA"})
 void permiteConsultarConFiltros(String rol) throws Exception {
  mvc.perform(get("/api/reportes/cartera").with(user("usuario").roles(rol)).param("origen","SUCIVE").param("tipoPadron","PAT").param("segmento","3")).andExpect(status().isOk());
  verify(service).consultar(com.intendencia.gestion_morosidad_api.shared.enums.OrigenDatos.SUCIVE,"PAT",3L);

 }
 @Test void consultaGestionesPorOrigenYFecha() throws Exception {
  var origen = com.intendencia.gestion_morosidad_api.shared.enums.OrigenDatos.SUCIVE;
  var desde = LocalDate.of(2026, 11, 1);
  var hasta = LocalDate.of(2026, 11, 30);
  when(service.consultarGestiones(origen, desde, hasta)).thenReturn(List.of(
   new ConteoGestion(1L, "Llamada", ResultadoGestion.RESPONDIO, 2)
  ));

  mvc.perform(get("/api/reportes/gestiones").with(user("ana").roles("ANALISTA"))
    .param("origen", "SUCIVE").param("desde", "2026-11-01").param("hasta", "2026-11-30"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$[0].accionNombre").value("Llamada"))
   .andExpect(jsonPath("$[0].respuesta").value("RESPONDIO"))
   .andExpect(jsonPath("$[0].cantidad").value(2));
 }

 @Test void exigeAutenticacionParaConsultarGestionesYRechazaFechasInvalidas() throws Exception {
  mvc.perform(get("/api/reportes/gestiones")).andExpect(status().isUnauthorized());
  mvc.perform(get("/api/reportes/gestiones").with(user("ana").roles("ANALISTA"))
    .param("desde", "2026-11-31")).andExpect(status().isBadRequest());
  verifyNoInteractions(service);
 }

 @Test void exigeAutenticacion() throws Exception {mvc.perform(get("/api/reportes/cartera")).andExpect(status().isUnauthorized());mvc.perform(get("/api/reportes/cartera/exportar")).andExpect(status().isUnauthorized());verifyNoInteractions(service);}
 @Test void rechazaOrigenInvalido() throws Exception {mvc.perform(get("/api/reportes/cartera").with(user("a").roles("ANALISTA")).param("origen","OTRO")).andExpect(status().isBadRequest());verifyNoInteractions(service);}

 @ParameterizedTest @ValueSource(strings={"ADMINISTRADOR","NOTIFICADOR"})
 void sinAnalistaNoExporta(String rol) throws Exception {
  mvc.perform(get("/api/reportes/cartera/exportar").with(user("usuario").roles(rol))).andExpect(status().isForbidden());
  verifyNoInteractions(service);
 }
 @Test void analistaYUsuarioConVariosRolesExportanConFiltros() throws Exception {
  var origen=com.intendencia.gestion_morosidad_api.shared.enums.OrigenDatos.SUCIVE;
  when(service.exportar(origen,"PAT",3L)).thenReturn(new byte[]{80,75});
  for(String[] roles:new String[][]{{"ANALISTA"},{"ADMINISTRADOR","NOTIFICADOR","ANALISTA"}})
   mvc.perform(get("/api/reportes/cartera/exportar").with(user("usuario").roles(roles)).param("origen","SUCIVE").param("tipoPadron","PAT").param("segmento","3"))
    .andExpect(status().isOk()).andExpect(header().string("Content-Disposition","attachment; filename=reporte-cartera.xlsx"));
  verify(service,times(2)).exportar(origen,"PAT",3L);
 }
}
