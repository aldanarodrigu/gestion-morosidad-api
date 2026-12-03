CREATE TABLE auditorias (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    usuario_id BIGINT NOT NULL,
    accion TEXT NOT NULL,
    valor_anterior JSONB,
    nuevo_valor JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT statement_timestamp()
);

CREATE INDEX idx_auditorias_created_at ON auditorias (created_at DESC, id DESC);
CREATE INDEX idx_auditorias_usuario_created_at ON auditorias (usuario_id, created_at DESC);

CREATE FUNCTION actualizar_fecha_auditoria() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    NEW.updated_at := clock_timestamp();
    RETURN NEW;
END;
$$;

CREATE TRIGGER auditorias_actualizar_fecha
    BEFORE UPDATE ON auditorias
    FOR EACH ROW EXECUTE FUNCTION actualizar_fecha_auditoria();
