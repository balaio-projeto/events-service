package br.com.balaio.events.event.application.usecase;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record PrevisaoEvento(
        Estado estado,
        String pontoId,
        String fuso,
        String fonte,
        Instant coletadoEm,
        boolean resumoDiario,
        List<Dia> dias
) {
    public enum Estado {
        DISPONIVEL, PARCIAL, FORA_DA_JANELA, SEM_COBERTURA, DESATUALIZADA,
        SEM_DATA, SEM_DADOS, INDISPONIVEL
    }

    public record Dia(
            LocalDate data,
            Instant inicioCoberto,
            Instant fimCoberto,
            Double temperaturaMinC,
            Double temperaturaMaxC,
            Double precipitacaoMm,
            Double probabilidadeHorariaMaxPct,
            Instant fimHoraProbabilidadeMax,
            boolean parcial
    ) {}

    public static PrevisaoEvento semSerie(Estado estado) {
        return new PrevisaoEvento(estado, null, null, null, null, false, List.of());
    }
}
