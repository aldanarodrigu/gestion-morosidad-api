package com.intendencia.gestion_morosidad_api.modules.seguimiento;

import static com.intendencia.gestion_morosidad_api.modules.seguimiento.SeguimientoDtos.*;

import com.intendencia.gestion_morosidad_api.modules.captura.CapturaDtos;
import com.intendencia.gestion_morosidad_api.modules.captura.CapturaDtos.Cuenta;
import com.intendencia.gestion_morosidad_api.modules.captura.CapturaDtos.EstadoCuenta;
import com.intendencia.gestion_morosidad_api.modules.captura.CapturaService;
import com.intendencia.gestion_morosidad_api.shared.enums.OrigenDatos;
import com.intendencia.gestion_morosidad_api.shared.exception.*;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Grupos privados de cuentas. Cada cuenta se compara desde la primera captura del grupo que la
 * incluye contra su estado actual, calculado con la misma lógica que las capturas y sin guardarlo.
 */
@Service
@RequiredArgsConstructor
public class SeguimientoService {
    static final int MINIMO_BUSQUEDA = 3;
    static final int MAXIMO_BUSQUEDA = 100;
    static final int SUGERENCIAS = 10;
    static final int MAXIMO_NOMBRE_CAPTURA = 100;
    private static final String FUERA_PERIODO = "FUERA_PERIODO";
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final SeguimientoRepository grupos;
    private final CapturaService capturas;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<CuentaEncontrada> buscarCuentas(String texto, OrigenDatos origen) {
        String buscado = texto.trim();
        if (buscado.length() < MINIMO_BUSQUEDA || buscado.length() > MAXIMO_BUSQUEDA) {
            throw new ReglaNegocioException("La búsqueda debe tener entre " + MINIMO_BUSQUEDA + " y "
                    + MAXIMO_BUSQUEDA + " caracteres.");
        }
        return grupos.buscar(buscado, origen, SUGERENCIAS);
    }

    @Transactional(readOnly = true)
    public List<Grupo> listar(String username) {
        return grupos.listar(usuario(username));
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Grupo crear(Crear peticion, String username) {
        Long usuario = usuario(username);
        var cuentas = normalizar(peticion.cuentas());
        Long id;
        try {
            id = grupos.crear(usuario, peticion.nombre().trim(), LocalDateTime.now(clock));
        } catch (DuplicateKeyException ex) {
            throw nombreRepetido();
        }
        if (peticion.capturaBaseId() != null) {
            grupos.asociarCaptura(id, capturas.obtener(peticion.capturaBaseId()).id());
        }
        guardarCuentas(id, peticion.nombre().trim(), cuentas, username);
        return grupo(id, usuario);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Grupo actualizar(Long id, Actualizar peticion, String username) {
        Long usuario = usuario(username);
        var cuentas = normalizar(peticion.cuentas());
        grupo(id, usuario);
        boolean actualizado;
        try {
            actualizado = grupos.actualizar(id, usuario, peticion.nombre().trim(), peticion.version(),
                    LocalDateTime.now(clock));
        } catch (DuplicateKeyException ex) {
            throw nombreRepetido();
        } catch (ConcurrencyFailureException ex) {
            // Otra transacción modificó la misma fila mientras esta esperaba.
            actualizado = false;
        }
        if (!actualizado) {
            throw new OperacionEnCursoException("El grupo cambió en otra pestaña o equipo. Tus cambios no se guardaron.");
        }
        guardarCuentas(id, peticion.nombre().trim(), cuentas, username);
        return grupo(id, usuario);
    }

    @Transactional
    public void registrarUso(Long id, String username) {
        if (!grupos.registrarUso(id, usuario(username), LocalDateTime.now(clock))) throw noExiste();
    }

    /** Las capturas del grupo se conservan. */
    @Transactional
    public void eliminar(Long id, String username) {
        if (!grupos.eliminar(id, usuario(username))) throw noExiste();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Avance avance(Long id, String username) {
        var grupo = grupo(id, usuario(username));
        var inicios = grupos.inicios(id);
        var cuentas = grupos.cuentas(id).stream().map(cuenta -> {
            var inicio = inicios.get(cuenta);
            var actual = capturas.estadoActual(cuenta).orElse(null);
            return new CuentaAvance(cuenta.cm(), cuenta.origen(), situacion(inicio, actual),
                    inicio == null ? null : inicio.fecha(), inicio == null ? null : inicio.estado(), actual);
        }).toList();
        return new Avance(grupo, cuentas);
    }

    /** Guarda una foto del grupo. No cambia el punto de partida de las cuentas que ya lo tienen. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public CapturaGuardada guardarCaptura(Long id, String username) {
        var grupo = grupo(id, usuario(username));
        var cuentas = grupos.cuentas(id);
        var existentes = existentes(cuentas);
        if (existentes.isEmpty()) {
            throw new ReglaNegocioException("Ninguna cuenta del grupo está disponible para guardar una captura.");
        }
        var captura = capturar(id, grupo.nombre(), existentes, username);
        return new CapturaGuardada(captura.id(), captura.nombre(), captura.fecha(), existentes.size(),
                cuentas.size() - existentes.size());
    }

    /** Fuera de período el saldo se informa en cero: compararlo mostraría una mejora que no existió. */
    static Situacion situacion(Inicio inicio, EstadoCuenta actual) {
        if (actual == null) return Situacion.NO_DISPONIBLE;
        if (inicio == null) return Situacion.SIN_INICIO;
        return FUERA_PERIODO.equals(inicio.estado().estado()) || FUERA_PERIODO.equals(actual.estado())
                ? Situacion.FUERA_PERIODO : Situacion.COMPARABLE;
    }

    /** Guarda las cuentas y, si alguna no tiene punto de partida, una captura del grupo. */
    private void guardarCuentas(Long id, String nombreGrupo, List<Cuenta> cuentas, String username) {
        var anteriores = new HashSet<>(grupos.cuentas(id));
        var capturadas = grupos.cuentasCapturadas(id);
        var sinInicio = cuentas.stream().filter(c -> !capturadas.contains(c)).toList();
        var existentes = sinInicio.isEmpty() ? List.<Cuenta>of() : existentes(cuentas);
        for (var cuenta : sinInicio) {
            // Las que ya estaban en el grupo pueden haber dejado de existir; las nuevas no.
            if (!anteriores.contains(cuenta) && !existentes.contains(cuenta)) {
                throw new RecursoNoEncontradoException("No existe el CM " + cuenta.cm() + " en " + cuenta.origen());
            }
        }
        grupos.reemplazarCuentas(id, cuentas);
        if (sinInicio.stream().anyMatch(existentes::contains)) capturar(id, nombreGrupo, existentes, username);
    }

    private CapturaDtos.Detalle capturar(Long id, String nombreGrupo, List<Cuenta> cuentas, String username) {
        String nombre = nombreCaptura(nombreGrupo, LocalDateTime.now(clock));
        var captura = capturas.crear(new CapturaDtos.Crear(nombre, cuentas), username);
        grupos.asociarCaptura(id, captura.id());
        return captura;
    }

    /** El grupo va primero para distinguir las capturas en la lista; si no entra, se recorta. */
    static String nombreCaptura(String grupo, LocalDateTime fecha) {
        String sufijo = " · Seguimiento " + fecha.format(FECHA);
        int disponible = MAXIMO_NOMBRE_CAPTURA - sufijo.length();
        if (grupo.length() <= disponible) return grupo + sufijo;
        int corte = disponible - 1;
        // No partir un carácter de dos unidades (por ejemplo, un emoji)
        if (Character.isHighSurrogate(grupo.charAt(corte - 1))) corte--;
        return grupo.substring(0, corte).stripTrailing() + "…" + sufijo;
    }

    private List<Cuenta> existentes(List<Cuenta> cuentas) {
        return cuentas.stream().filter(c -> capturas.estadoActual(c).isPresent()).toList();
    }

    private static List<Cuenta> normalizar(List<Cuenta> cuentas) {
        var normalizadas = cuentas.stream().map(c -> new Cuenta(c.cm().trim(), c.origen())).toList();
        if (new HashSet<>(normalizadas).size() != normalizadas.size()) {
            throw new ReglaNegocioException("Hay CM repetidos para el mismo origen.");
        }
        return normalizadas;
    }

    private Long usuario(String username) {
        return grupos.usuarioId(username)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe el usuario"));
    }

    private Grupo grupo(Long id, Long usuario) {
        return grupos.obtener(id, usuario).orElseThrow(SeguimientoService::noExiste);
    }

    private static RecursoNoEncontradoException noExiste() {
        return new RecursoNoEncontradoException("No existe el grupo de seguimiento");
    }

    private static RecursoYaExisteException nombreRepetido() {
        return new RecursoYaExisteException("Ya tenés un grupo con ese nombre.");
    }
}
