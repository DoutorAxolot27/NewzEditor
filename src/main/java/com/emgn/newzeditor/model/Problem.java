package com.emgn.newzeditor.model;

/**
 * Um problema encontrado no projeto.
 * @param where   item com problema, ex.: "clips[1] (c2)"
 * @param kind    tipo, para a interface decidir o que oferecer (ex.: relocalizar mídia)
 */
public record Problem(Severity severity, Kind kind, String where, String message) {

    public enum Severity { ERROR, WARNING }

    public enum Kind { JSON, STRUCTURE, REFERENCE, RANGE, MEDIA_MISSING, MEDIA_BROKEN, MEDIA_INFO }

    public static Problem error(Kind kind, String where, String message) {
        return new Problem(Severity.ERROR, kind, where, message);
    }

    public static Problem warning(Kind kind, String where, String message) {
        return new Problem(Severity.WARNING, kind, where, message);
    }

    public boolean isError() { return severity == Severity.ERROR; }

    /** Impede de salvar? Mídia que sumiu ou que não dá para ler só impede de exportar (ela pode ser trocada depois). */
    public boolean blocksSave() { return isError() && kind != Kind.MEDIA_MISSING && kind != Kind.MEDIA_BROKEN; }

    @Override
    public String toString() {
        return (isError() ? "ERRO  " : "AVISO ") + (where.isEmpty() ? "" : where + ": ") + message;
    }
}
