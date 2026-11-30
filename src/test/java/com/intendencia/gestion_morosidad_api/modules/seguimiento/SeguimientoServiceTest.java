package com.intendencia.gestion_morosidad_api.modules.seguimiento;

import static com.intendencia.gestion_morosidad_api.modules.seguimiento.SeguimientoDtos.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.intendencia.gestion_morosidad_api.modules.captura.CapturaDtos;
import com.intendencia.gestion_morosidad_api.modules.captura.CapturaDtos.Cuenta;
import com.intendencia.gestion_morosidad_api.modules.captura.CapturaDtos.EstadoCuenta;
import com.intendencia.gestion_morosidad_api.modules.captura.CapturaService;
import com.intendencia.gestion_morosidad_api.shared.enums.OrigenDatos;
import com.intendencia.gestion_morosidad_api.shared.exception.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DuplicateKeyException;

class SeguimientoServiceTest {
    final SeguimientoRepository grupos = mock(SeguimientoRepository.class);
    final CapturaService capturas = mock(CapturaService.class);
    final SeguimientoService service = new SeguimientoService(grupos, capturas,
            Clock.fixed(Instant.parse("2026-11-30T15:00:00Z"), ZoneId.of("America/Montevideo")));
    final Cuenta a = new Cuenta("1", OrigenDatos.INTENDENCIA);
    final Cuenta b = new Cuenta("1", OrigenDatos.SUCIVE);

    static EstadoCuenta estado(Cuenta c, String estado) {
        return new EstadoCuenta(c.cm(), c.origen(), "7", "CIU", "Persona", null, BigDecimal.TEN, estado,
                null, null, null, null);
    }

    @BeforeEach void preparar() {
        when(grupos.usuarioId("ana")).thenReturn(Optional.of(5L));
        when(grupos.obtener(9L, 5L)).thenReturn(Optional.of(new Grupo(9L, "G", null, 0, 1)));
        when(grupos.crear(eq(5L), anyString(), any())).thenReturn(9L);
        when(grupos.actualizar(anyLong(), anyLong(), anyString(), anyInt(), any())).thenReturn(true);
        when(capturas.estadoActual(any())).thenAnswer(i -> Optional.of(estado(i.getArgument(0), "PENDIENTE")));
        when(capturas.crear(any(), anyString())).thenAnswer(i -> {
            CapturaDtos.Crear c = i.getArgument(0);
            return new CapturaDtos.Detalle(40L, c.nombre(), LocalDateTime.of(2026, 11, 30, 12, 0), "ana", List.of());
        });
    }

    @Test void alCrearGuardaLaPrimeraCapturaConElNombreDelGrupo() {
        service.crear(new Crear(" Privado ", List.of(new Cuenta(" 1 ", OrigenDatos.INTENDENCIA), b), null), "ana");
        verify(grupos).crear(eq(5L), eq("Privado"), any());
        verify(capturas).crear(new CapturaDtos.Crear("Privado · Seguimiento 30/11/2026", List.of(a, b)), "ana");
        verify(grupos).asociarCaptura(9L, 40L);
    }

    @Test void desdeUnaCapturaLaUsaComoInicioSinCrearOtra() {
        when(capturas.obtener(3L)).thenReturn(new CapturaDtos.Detalle(3L, "Octubre", null, "otro", List.of()));
        when(grupos.cuentasCapturadas(9L)).thenReturn(Set.of(a));
        service.crear(new Crear("G", List.of(a), 3L), "ana");
        verify(grupos).asociarCaptura(9L, 3L);
        verify(capturas, never()).crear(any(), any());
    }

    @Test void soloUnaCuentaSinInicioGeneraOtraCaptura() {
        when(grupos.cuentas(9L)).thenReturn(List.of(a));
        when(grupos.cuentasCapturadas(9L)).thenReturn(Set.of(a));
        service.actualizar(9L, new Actualizar("Otro nombre", List.of(a), 0), "ana");
        verify(capturas, never()).crear(any(), any());
        service.actualizar(9L, new Actualizar("Otro nombre", List.of(a, b), 1), "ana");
        verify(capturas).crear(new CapturaDtos.Crear("Otro nombre · Seguimiento 30/11/2026", List.of(a, b)), "ana");
    }

    @Test void unaCuentaQueDejoDeExistirNoImpideEditarPeroUnaNuevaInexistenteSi() {
        when(grupos.cuentas(9L)).thenReturn(List.of(a));
        when(grupos.cuentasCapturadas(9L)).thenReturn(Set.of(a));
        when(capturas.estadoActual(a)).thenReturn(Optional.empty());
        service.actualizar(9L, new Actualizar("G", List.of(a, b), 0), "ana");
        verify(capturas).crear(new CapturaDtos.Crear("G · Seguimiento 30/11/2026", List.of(b)), "ana");

        var inexistente = new Cuenta("999", OrigenDatos.SUCIVE);
        when(capturas.estadoActual(inexistente)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.actualizar(9L, new Actualizar("G", List.of(a, inexistente), 0), "ana"))
                .isInstanceOf(RecursoNoEncontradoException.class).hasMessageContaining("999");
        verify(grupos, never()).reemplazarCuentas(9L, List.of(a, inexistente));
    }

    @Test void rechazaRepetidasNombreDuplicadoConflictoYGrupoAjeno() {
        assertThatThrownBy(() -> service.crear(new Crear("G", List.of(a, new Cuenta(" 1", OrigenDatos.INTENDENCIA)), null), "ana"))
                .isInstanceOf(ReglaNegocioException.class);
        when(grupos.crear(eq(5L), eq("Repetido"), any())).thenThrow(new DuplicateKeyException("x"));
        assertThatThrownBy(() -> service.crear(new Crear("Repetido", List.of(a), null), "ana"))
                .isInstanceOf(RecursoYaExisteException.class);
        when(grupos.actualizar(eq(9L), eq(5L), anyString(), eq(7), any())).thenReturn(false);
        when(grupos.actualizar(eq(9L), eq(5L), anyString(), eq(8), any())).thenThrow(new CannotAcquireLockException("x"));
        for (int version : new int[] {7, 8}) {
            assertThatThrownBy(() -> service.actualizar(9L, new Actualizar("G", List.of(a), version), "ana"))
                    .isInstanceOf(OperacionEnCursoException.class);
        }
        assertThatThrownBy(() -> service.avance(10L, "ana")).isInstanceOf(RecursoNoEncontradoException.class);
        assertThatThrownBy(() -> service.eliminar(10L, "ana")).isInstanceOf(RecursoNoEncontradoException.class);
        verify(grupos, never()).reemplazarCuentas(anyLong(), any());
    }

    @Test void soloComparaCuentasDentroDelPeriodoEnAmbosMomentos() {
        var inicio = new Inicio(LocalDateTime.now(), estado(a, "PENDIENTE"));
        assertThat(SeguimientoService.situacion(inicio, estado(a, "SIN_DEUDA_PENDIENTE"))).isEqualTo(Situacion.COMPARABLE);
        assertThat(SeguimientoService.situacion(inicio, estado(a, "FUERA_PERIODO"))).isEqualTo(Situacion.FUERA_PERIODO);
        assertThat(SeguimientoService.situacion(new Inicio(null, estado(a, "FUERA_PERIODO")), estado(a, "PENDIENTE")))
                .isEqualTo(Situacion.FUERA_PERIODO);
        assertThat(SeguimientoService.situacion(inicio, null)).isEqualTo(Situacion.NO_DISPONIBLE);
        assertThat(SeguimientoService.situacion(null, estado(a, "PENDIENTE"))).isEqualTo(Situacion.SIN_INICIO);
    }

    @Test void guardarCapturaOmiteLasQueNoExistenYFallaSiNoQuedaNinguna() {
        when(grupos.cuentas(9L)).thenReturn(List.of(a, b));
        when(capturas.estadoActual(b)).thenReturn(Optional.empty());
        var guardada = service.guardarCaptura(9L, "ana");
        assertThat(guardada.cantidadCuentas()).isEqualTo(1);
        assertThat(guardada.omitidas()).isEqualTo(1);
        assertThat(guardada.nombre()).isEqualTo("G · Seguimiento 30/11/2026");
        when(capturas.estadoActual(a)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.guardarCaptura(9L, "ana")).isInstanceOf(ReglaNegocioException.class);
    }

    @Test void recortaElNombreDelGrupoSinSuperarElMaximoNiPartirCaracteres() {
        var fecha = LocalDateTime.of(2026, 11, 30, 12, 0);
        String sufijo = " · Seguimiento 30/11/2026";
        String justo = "a".repeat(100 - sufijo.length());
        assertThat(SeguimientoService.nombreCaptura(justo, fecha)).isEqualTo(justo + sufijo).hasSize(100);
        assertThat(SeguimientoService.nombreCaptura("a".repeat(100), fecha)).hasSize(100).endsWith("a…" + sufijo);
        String conEmoji = "a".repeat(justo.length() - 2) + "😀" + "b".repeat(20);
        assertThat(SeguimientoService.nombreCaptura(conEmoji, fecha))
                .isEqualTo("a".repeat(justo.length() - 2) + "…" + sufijo);
    }

    @Test void laBusquedaExigeEntreTresYCienCaracteres() {
        for (String texto : List.of("  12 ", "x".repeat(101))) {
            assertThatThrownBy(() -> service.buscarCuentas(texto, null)).isInstanceOf(ReglaNegocioException.class);
        }
        verify(grupos, never()).buscar(any(), any(), anyInt());
        service.buscarCuentas(" 123 ", OrigenDatos.SUCIVE);
        verify(grupos).buscar("123", OrigenDatos.SUCIVE, 10);
    }
}
