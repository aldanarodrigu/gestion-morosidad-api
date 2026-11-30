package com.intendencia.gestion_morosidad_api.modules.seguimiento;

import static com.intendencia.gestion_morosidad_api.modules.seguimiento.SeguimientoDtos.*;

import com.intendencia.gestion_morosidad_api.modules.captura.CapturaDtos.Cuenta;
import com.intendencia.gestion_morosidad_api.modules.captura.CapturaRepository;
import com.intendencia.gestion_morosidad_api.shared.busqueda.TextoBusqueda;
import com.intendencia.gestion_morosidad_api.shared.enums.OrigenDatos;
import java.time.LocalDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Todas las consultas de grupos reciben el usuario: un grupo ajeno se comporta como inexistente. */
@Repository
@RequiredArgsConstructor
public class SeguimientoRepository {
    private static final String GRUPO = """
            SELECT g.id, g.nombre, g.ultimo_uso, g.version,
                   (SELECT count(*) FROM grupo_seguimiento_cuentas c WHERE c.grupo_id = g.id) AS cantidad
            FROM grupos_seguimiento g
            WHERE g.usuario_id = ?
            """;
    private static final RowMapper<Grupo> A_GRUPO = (r, n) -> new Grupo(r.getLong("id"), r.getString("nombre"),
            r.getObject("ultimo_uso", LocalDateTime.class), r.getInt("version"), r.getInt("cantidad"));
    private static final RowMapper<Cuenta> A_CUENTA =
            (r, n) -> new Cuenta(r.getString("cm"), OrigenDatos.valueOf(r.getString("origen")));

    private final JdbcTemplate jdbc;

    /** Primero el CM exacto, después los que empiezan igual y al final el resto. */
    public List<CuentaEncontrada> buscar(String texto, OrigenDatos origen, int limite) {
        String contiene = TextoBusqueda.contiene(texto);
        String normalizado = TextoBusqueda.normalizar(texto);
        var parametros = new ArrayList<Object>();
        var sql = new StringBuilder("""
                SELECT p.cm, p.origen, p.numero_padron, p.tipo_padron, p.matricula, c.nombre, c.documento
                FROM padrones p JOIN contribuyentes c ON c.id = p.contribuyente_id
                WHERE (lower(p.cm) LIKE ? ESCAPE '\\' OR lower(p.numero_padron) LIKE ? ESCAPE '\\'
                    OR lower(p.matricula) LIKE ? ESCAPE '\\' OR lower(c.documento) LIKE ? ESCAPE '\\'
                    OR regexp_replace(pg_catalog.normalize(lower(c.nombre), 'NFD'), ?, '', 'g') LIKE ? ESCAPE '\\')
                """);
        Collections.addAll(parametros, contiene, contiene, contiene, contiene,
                TextoBusqueda.MARCAS_DIACRITICAS, contiene);
        if (origen != null) {
            sql.append(" AND p.origen = ?");
            parametros.add(origen.name());
        }
        sql.append("""
                 ORDER BY CASE WHEN lower(p.cm) = ? THEN 0 WHEN lower(p.cm) LIKE ? ESCAPE '\\' THEN 1 ELSE 2 END,
                          c.nombre, p.cm, p.origen
                LIMIT ?
                """);
        Collections.addAll(parametros, normalizado, contiene.substring(1), limite);
        return jdbc.query(sql.toString(), (r, n) -> new CuentaEncontrada(r.getString("cm"),
                OrigenDatos.valueOf(r.getString("origen")), r.getString("numero_padron"), r.getString("tipo_padron"),
                r.getString("matricula"), r.getString("nombre"), r.getString("documento")), parametros.toArray());
    }

    public Optional<Long> usuarioId(String username) {
        return jdbc.queryForList("SELECT id FROM usuarios WHERE username = ?", Long.class, username).stream().findFirst();
    }

    public List<Grupo> listar(Long usuario) {
        return jdbc.query(GRUPO + " ORDER BY g.ultimo_uso DESC, g.id DESC", A_GRUPO, usuario);
    }

    public Optional<Grupo> obtener(Long id, Long usuario) {
        return jdbc.query(GRUPO + " AND g.id = ?", A_GRUPO, usuario, id).stream().findFirst();
    }

    public Long crear(Long usuario, String nombre, LocalDateTime fecha) {
        return jdbc.queryForObject("""
                INSERT INTO grupos_seguimiento(usuario_id, nombre, fecha_creacion, ultimo_uso)
                VALUES (?, ?, ?, ?) RETURNING id
                """, Long.class, usuario, nombre, fecha, fecha);
    }

    /** Devuelve false si el grupo no está en la versión esperada. */
    public boolean actualizar(Long id, Long usuario, String nombre, int version, LocalDateTime uso) {
        return jdbc.update("""
                UPDATE grupos_seguimiento SET nombre = ?, ultimo_uso = ?, version = version + 1
                WHERE id = ? AND usuario_id = ? AND version = ?
                """, nombre, uso, id, usuario, version) == 1;
    }

    public boolean registrarUso(Long id, Long usuario, LocalDateTime uso) {
        return jdbc.update("UPDATE grupos_seguimiento SET ultimo_uso = ? WHERE id = ? AND usuario_id = ?",
                uso, id, usuario) == 1;
    }

    public boolean eliminar(Long id, Long usuario) {
        return jdbc.update("DELETE FROM grupos_seguimiento WHERE id = ? AND usuario_id = ?", id, usuario) == 1;
    }

    public List<Cuenta> cuentas(Long grupo) {
        return jdbc.query("SELECT cm, origen FROM grupo_seguimiento_cuentas WHERE grupo_id = ? ORDER BY origen, cm",
                A_CUENTA, grupo);
    }

    public void reemplazarCuentas(Long grupo, List<Cuenta> cuentas) {
        jdbc.update("DELETE FROM grupo_seguimiento_cuentas WHERE grupo_id = ?", grupo);
        jdbc.batchUpdate("INSERT INTO grupo_seguimiento_cuentas(grupo_id, origen, cm) VALUES (?, ?, ?)",
                cuentas.stream().map(c -> new Object[] {grupo, c.origen().name(), c.cm()}).toList());
    }

    public void asociarCaptura(Long grupo, Long captura) {
        jdbc.update("INSERT INTO grupo_seguimiento_capturas(grupo_id, captura_id) VALUES (?, ?)", grupo, captura);
    }

    /** Cuentas con punto de partida, incluidas las que se hayan quitado del grupo. */
    public Set<Cuenta> cuentasCapturadas(Long grupo) {
        return new HashSet<>(jdbc.query("""
                SELECT DISTINCT d.cm, d.origen FROM grupo_seguimiento_capturas x
                JOIN captura_cuentas d ON d.captura_id = x.captura_id
                WHERE x.grupo_id = ?
                """, A_CUENTA, grupo));
    }

    public Map<Cuenta, Inicio> inicios(Long grupo) {
        var resultado = new HashMap<Cuenta, Inicio>();
        jdbc.query("""
                SELECT DISTINCT ON (d.origen, d.cm) d.*, k.fecha AS fecha_captura
                FROM grupo_seguimiento_capturas x
                JOIN capturas_cartera k ON k.id = x.captura_id
                JOIN captura_cuentas d ON d.captura_id = k.id
                WHERE x.grupo_id = ?
                ORDER BY d.origen, d.cm, k.fecha, k.id
                """, (r, n) -> new Inicio(r.getObject("fecha_captura", LocalDateTime.class),
                        CapturaRepository.CUENTA.mapRow(r, n)), grupo)
                .forEach(i -> resultado.put(new Cuenta(i.estado().cm(), i.estado().origen()), i));
        return resultado;
    }
}
