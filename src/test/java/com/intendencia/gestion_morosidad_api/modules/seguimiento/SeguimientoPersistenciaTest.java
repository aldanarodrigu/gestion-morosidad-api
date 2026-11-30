package com.intendencia.gestion_morosidad_api.modules.seguimiento;

import static com.intendencia.gestion_morosidad_api.modules.seguimiento.SeguimientoDtos.*;
import static org.assertj.core.api.Assertions.*;

import com.intendencia.gestion_morosidad_api.modules.captura.CapturaDtos;
import com.intendencia.gestion_morosidad_api.modules.captura.CapturaDtos.Cuenta;
import com.intendencia.gestion_morosidad_api.modules.captura.CapturaService;
import com.intendencia.gestion_morosidad_api.shared.enums.OrigenDatos;
import com.intendencia.gestion_morosidad_api.shared.exception.*;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Solo contra una base PostgreSQL desechable: limpia las tablas que usa antes de cada prueba. */
@EnabledIfEnvironmentVariable(named = "SEGUIMIENTO_TEST_DB_URL", matches = ".+")
@SpringBootTest(properties = "sincronizacion.automatica.habilitada=false")
class SeguimientoPersistenciaTest {
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> System.getenv("SEGUIMIENTO_TEST_DB_URL"));
        r.add("spring.datasource.username", () -> System.getenv("SEGUIMIENTO_TEST_DB_USER"));
        r.add("spring.datasource.password", () -> System.getenv("SEGUIMIENTO_TEST_DB_PASSWORD"));
    }

    @Autowired SeguimientoService service;
    @Autowired CapturaService capturas;
    @Autowired JdbcTemplate jdbc;

    final Cuenta a = new Cuenta("SEG-100", OrigenDatos.INTENDENCIA);
    final Cuenta aSucive = new Cuenta("SEG-100", OrigenDatos.SUCIVE);
    final Cuenta b = new Cuenta("SEG-1001", OrigenDatos.INTENDENCIA);

    @BeforeEach void datos() {
        jdbc.update("DELETE FROM grupos_seguimiento");
        jdbc.update("DELETE FROM captura_cuentas WHERE cm LIKE 'SEG-%'");
        jdbc.update("DELETE FROM capturas_cartera k WHERE NOT EXISTS (SELECT 1 FROM captura_cuentas c WHERE c.captura_id = k.id)");
        jdbc.update("DELETE FROM deuda WHERE padron_id IN (SELECT id FROM padrones WHERE cm LIKE 'SEG-%')");
        jdbc.update("DELETE FROM padrones WHERE cm LIKE 'SEG-%'");
        jdbc.update("DELETE FROM contribuyentes WHERE id = 990001");
        for (String u : List.of("seg-ana", "seg-juan")) {
            jdbc.update("INSERT INTO usuarios(username, password, activo) VALUES (?, 'hash-ficticio', true) ON CONFLICT DO NOTHING", u);
        }
        jdbc.update("INSERT INTO contribuyentes(id, nombre, documento) VALUES (990001, 'RODRÍGUEZ Ñandú 100%', 'D-77')");
        padron(990001, a, 100);
        padron(990002, aSucive, null);
        padron(990003, b, 50);
    }

    void padron(long id, Cuenta c, Integer deuda) {
        jdbc.update("INSERT INTO padrones(id, cm, origen, numero_padron, matricula, contribuyente_id) VALUES (?,?,?,?,?,990001)",
                id, c.cm(), c.origen().name(), "P" + id, "MAT" + id);
        if (deuda != null) {
            jdbc.update("INSERT INTO deuda(id, padron_id, importe, deuda_desde, estado, fecha_creacion, fecha_actualizacion) VALUES (?,?,?,'2026-01-01','PENDIENTE',now(),now())",
                    id, id, deuda);
        }
    }

    CuentaAvance cuenta(Avance avance, Cuenta c) {
        return avance.cuentas().stream().filter(x -> x.cm().equals(c.cm()) && x.origen() == c.origen()).findFirst().orElseThrow();
    }

    @Test void comparaDesdeLaPrimeraCapturaYVerElAvanceNoGuardaOtra() {
        var grupo = service.crear(new Crear("Grupo", List.of(a, aSucive), null), "seg-ana");
        assertThat(grupo.cantidadCuentas()).isEqualTo(2);
        jdbc.update("UPDATE deuda SET importe = 80 WHERE id = 990001");
        service.guardarCaptura(grupo.id(), "seg-ana");
        jdbc.update("UPDATE deuda SET importe = 70 WHERE id = 990001");
        int antes = capturas.listar().size();

        var avance = service.avance(grupo.id(), "seg-ana");

        assertThat(cuenta(avance, a).inicial().importe()).isEqualByComparingTo("100");
        assertThat(cuenta(avance, a).actual().importe()).isEqualByComparingTo("70");
        assertThat(cuenta(avance, aSucive).situacion()).isEqualTo(Situacion.COMPARABLE);
        assertThat(cuenta(avance, aSucive).actual().estado()).isEqualTo("SIN_DEUDA_PENDIENTE");
        assertThat(capturas.listar()).hasSize(antes);
    }

    @Test void agregarQuitarYVolverAAgregarConservaElInicio() {
        var grupo = service.crear(new Crear("Grupo", List.of(a), null), "seg-ana");
        jdbc.update("UPDATE deuda SET importe = 10 WHERE id = 990001");
        grupo = service.actualizar(grupo.id(), new Actualizar("Grupo", List.of(b), grupo.version()), "seg-ana");
        int antes = capturas.listar().size();
        grupo = service.actualizar(grupo.id(), new Actualizar("Grupo", List.of(a, b), grupo.version()), "seg-ana");
        assertThat(capturas.listar()).hasSize(antes);
        var avance = service.avance(grupo.id(), "seg-ana");
        assertThat(cuenta(avance, a).inicial().importe()).isEqualByComparingTo("100");
        assertThat(cuenta(avance, b).desde()).isAfter(cuenta(avance, a).desde());
        assertThat(grupo.version()).isEqualTo(2);
    }

    @Test void unaCapturaAjenaSirveDeInicioParaVariosGruposYNoSeBorraConEllos() {
        var captura = capturas.crear(new CapturaDtos.Crear("Octubre", List.of(a)), "seg-juan");
        jdbc.update("UPDATE deuda SET importe = 40 WHERE id = 990001");
        var uno = service.crear(new Crear("Uno", List.of(a), captura.id()), "seg-ana");
        var dos = service.crear(new Crear("Dos", List.of(a, b), captura.id()), "seg-ana");
        assertThat(cuenta(service.avance(uno.id(), "seg-ana"), a).inicial().importe()).isEqualByComparingTo("100");
        assertThat(cuenta(service.avance(dos.id(), "seg-ana"), a).inicial().importe()).isEqualByComparingTo("100");
        assertThat(cuenta(service.avance(dos.id(), "seg-ana"), b).inicial().importe()).isEqualByComparingTo("50");
        service.eliminar(uno.id(), "seg-ana");
        assertThat(capturas.obtener(captura.id()).cuentas()).hasSize(1);
    }

    @Test void fueraDePeriodoYNoDisponibleQuedanIdentificadasYSePuedeSeguirEditando() {
        var grupo = service.crear(new Crear("Grupo", List.of(a, b), null), "seg-ana");
        jdbc.update("UPDATE deuda SET en_periodo_gestion = false WHERE id = 990001");
        jdbc.update("DELETE FROM deuda WHERE id = 990003");
        jdbc.update("DELETE FROM padrones WHERE id = 990003");
        var avance = service.avance(grupo.id(), "seg-ana");
        assertThat(cuenta(avance, a).situacion()).isEqualTo(Situacion.FUERA_PERIODO);
        assertThat(cuenta(avance, b).situacion()).isEqualTo(Situacion.NO_DISPONIBLE);
        assertThat(cuenta(avance, b).inicial().nombre()).contains("RODRÍGUEZ");
        assertThat(service.guardarCaptura(grupo.id(), "seg-ana").omitidas()).isEqualTo(1);
        service.actualizar(grupo.id(), new Actualizar("Nuevo nombre", List.of(a, b), grupo.version()), "seg-ana");
        assertThat(service.listar("seg-ana").getFirst().nombre()).isEqualTo("Nuevo nombre");
    }

    @Test void losGruposSonPrivados() {
        var grupo = service.crear(new Crear("Grupo", List.of(a), null), "seg-ana");
        assertThat(service.listar("seg-juan")).isEmpty();
        List<org.assertj.core.api.ThrowableAssert.ThrowingCallable> accesos = List.of(
                () -> service.avance(grupo.id(), "seg-juan"),
                () -> service.actualizar(grupo.id(), new Actualizar("Robado", List.of(b), 0), "seg-juan"),
                () -> service.registrarUso(grupo.id(), "seg-juan"),
                () -> service.guardarCaptura(grupo.id(), "seg-juan"),
                () -> service.eliminar(grupo.id(), "seg-juan"));
        for (var acceso : accesos) assertThatThrownBy(acceso).isInstanceOf(RecursoNoEncontradoException.class);
        assertThat(service.listar("seg-ana").getFirst().nombre()).isEqualTo("Grupo");
        // Otro usuario sí puede usar el mismo nombre
        service.crear(new Crear("grupo", List.of(a), null), "seg-juan");
    }

    @Test void siAlgoFallaNoQuedaNadaGuardado() {
        int antes = capturas.listar().size();
        assertThatThrownBy(() -> service.crear(new Crear("Parcial",
                List.of(a, new Cuenta("SEG-NO", OrigenDatos.SUCIVE)), null), "seg-ana"))
                .isInstanceOf(RecursoNoEncontradoException.class);
        assertThat(service.listar("seg-ana")).isEmpty();
        assertThat(capturas.listar()).hasSize(antes);

        var grupo = service.crear(new Crear("Grupo", List.of(a), null), "seg-ana");
        assertThatThrownBy(() -> service.crear(new Crear(" GRUPO ", List.of(a), null), "seg-ana"))
                .isInstanceOf(RecursoYaExisteException.class);
        service.actualizar(grupo.id(), new Actualizar("Grupo", List.of(a, b), 0), "seg-ana");
        assertThatThrownBy(() -> service.actualizar(grupo.id(), new Actualizar("Viejo", List.of(a), 0), "seg-ana"))
                .isInstanceOf(OperacionEnCursoException.class);
        assertThat(service.listar("seg-ana").getFirst().cantidadCuentas()).isEqualTo(2);
    }

    @Test void elUltimoUsadoQuedaPrimero() {
        var uno = service.crear(new Crear("Uno", List.of(a), null), "seg-ana");
        service.crear(new Crear("Dos", List.of(a), null), "seg-ana");
        assertThat(service.listar("seg-ana").getFirst().nombre()).isEqualTo("Dos");
        service.registrarUso(uno.id(), "seg-ana");
        assertThat(service.listar("seg-ana").getFirst().nombre()).isEqualTo("Uno");
    }

    @Test void buscaPorTodosLosDatosSinTildesConOrigenYTrataLosComodinesComoTexto() {
        assertThat(service.buscarCuentas("seg-100", null)).extracting(CuentaEncontrada::cm)
                .containsExactly("SEG-100", "SEG-100", "SEG-1001");
        for (String texto : List.of("rodriguez nandu", "d-77", "mat990002", "p990002")) {
            assertThat(service.buscarCuentas(texto, OrigenDatos.SUCIVE)).as(texto)
                    .extracting(CuentaEncontrada::origen).containsExactly(OrigenDatos.SUCIVE);
        }
        assertThat(service.buscarCuentas("100%", null)).hasSize(3);
        assertThat(service.buscarCuentas("SEG%1", null)).isEmpty();
        assertThat(service.buscarCuentas("SEG_1", null)).isEmpty();
    }
}
