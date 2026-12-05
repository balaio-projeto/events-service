package br.com.balaio.events.event.application.usecase;

import br.com.balaio.events.event.application.port.PrevisaoHorariaPort;
import br.com.balaio.events.event.application.port.PrevisaoHorariaPort.Hora;
import br.com.balaio.events.event.application.port.PrevisaoHorariaPort.Ponto;
import br.com.balaio.events.event.application.port.PrevisaoHorariaPort.Serie;
import br.com.balaio.events.event.application.usecase.PrevisaoEvento.Estado;
import br.com.balaio.events.event.domain.Evento;
import br.com.balaio.events.event.domain.StatusAprovacao;
import br.com.balaio.events.event.domain.StatusPublicacao;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class ConsultarPrevisaoEventoTest {
    private static final ZoneId FUSO = ZoneId.of("America/Recife");
    private static final LocalDate DATA = LocalDate.of(2026, 12, 6);
    private static final Instant MEIA_NOITE = DATA.atStartOfDay(FUSO).toInstant();
    private static final Instant COLETA = MEIA_NOITE.minus(1, ChronoUnit.HOURS);
    private static final Clock AGORA = Clock.fixed(MEIA_NOITE, ZoneOffset.UTC);
    private static final Ponto RECIFE = new Ponto("recife-pe", -8.0476, -34.877, 20, FUSO);

    @Test
    void confirmaFusoMunicipioUfEHoraAnteriorDaPrecipitacao() {
        PrevisaoHorariaPort porta = (cidade, uf) -> {
            assertThat(cidade).isEqualTo("recife");
            assertThat(uf).isEqualTo("PE");
            return List.of(serie(COLETA, false));
        };

        var previsao = executar(porta, feira("  Récife - pe ", DATA, DATA, "14:00", "16:00", -8.06));
        assertThat(previsao.estado()).isEqualTo(Estado.DISPONIVEL);
        assertThat(previsao.fuso()).isEqualTo("America/Recife");
        for (String cidade : List.of("Recife/PE", "Recife (PE)", "Recife PE")) {
            assertThat(executar(porta, feira(cidade, DATA, DATA, "14:00", "16:00", -8.06)).estado())
                    .isEqualTo(Estado.DISPONIVEL);
        }
        assertThat(previsao.dias()).singleElement().satisfies(dia -> {
            assertThat(dia.inicioCoberto()).isEqualTo("2026-12-06T17:00:00Z");
            assertThat(dia.fimCoberto()).isEqualTo("2026-12-06T19:00:00Z");
            assertThat(dia.temperaturaMinC()).isEqualTo(14);
            assertThat(dia.temperaturaMaxC()).isEqualTo(15);
            assertThat(dia.precipitacaoMm()).isZero();
            assertThat(dia.probabilidadeHorariaMaxPct()).isEqualTo(80);
            assertThat(dia.fimHoraProbabilidadeMax()).isEqualTo("2026-12-06T19:00:00Z");
        });
    }

    @Test
    void distingueChuvaAusenteDeZeroEExcluiHorasFracionadas() {
        var semAcumulo = executar((c, u) -> List.of(serie(COLETA, true)),
                feira("Recife", DATA, DATA, "14:00", "16:00", -8.06));
        assertThat(semAcumulo.estado()).isEqualTo(Estado.PARCIAL);
        assertThat(semAcumulo.dias().getFirst().precipitacaoMm()).isNull();

        var parcial = executar((c, u) -> List.of(serie(COLETA, false)),
                feira("Recife", DATA, DATA, "14:30", "16:30", -8.06));
        assertThat(parcial.estado()).isEqualTo(Estado.PARCIAL);
        assertThat(parcial.dias().getFirst().temperaturaMinC()).isEqualTo(15);
        assertThat(parcial.dias().getFirst().probabilidadeHorariaMaxPct()).isEqualTo(80);
        assertThat(parcial.dias().getFirst().precipitacaoMm()).isNull();
    }

    @Test
    void divideDiasDaAgendaEIdentificaResumoDiarioECorteDaJanela() {
        PrevisaoHorariaPort porta = (c, u) -> List.of(serie(COLETA, false));
        var variosDias = executar(porta, feira("Recife", DATA, DATA.plusDays(1), "14:00", "16:00", -8.06));
        assertThat(variosDias.resumoDiario()).isFalse();
        assertThat(variosDias.dias()).extracting(PrevisaoEvento.Dia::data).containsExactly(DATA, DATA.plusDays(1));
        var semHorario = executar(porta, feira("Recife", DATA, DATA.plusDays(2), null, null, -8.06));
        assertThat(semHorario.resumoDiario()).isTrue();
        assertThat(semHorario.estado()).isEqualTo(Estado.PARCIAL);
        assertThat(semHorario.dias()).hasSize(2);
    }

    @Test
    void distingueForaDaJanelaSemCoberturaSemDataSemLoteVencidoEFalhaTecnica() {
        var evento = feira("Recife", DATA, DATA, "14:00", "16:00", -8.06);
        PrevisaoHorariaPort porta = (c, u) -> List.of(serie(COLETA, false));
        assertThat(executar(porta, feira("Recife", DATA.plusDays(5), DATA.plusDays(5), null, null, -8.06)).estado())
                .isEqualTo(Estado.FORA_DA_JANELA);
        assertThat(executar(porta, feira("Recife", DATA, DATA, null, null, -9)).estado())
                .isEqualTo(Estado.SEM_COBERTURA);
        assertThat(executar((c, u) -> List.of(), feira("Olinda", DATA, DATA, null, null, -8.02)).estado())
                .isEqualTo(Estado.SEM_COBERTURA);
        assertThat(executar(porta, feira("Recife", null, null, null, null, -8.06)).estado())
                .isEqualTo(Estado.SEM_DATA);
        assertThat(executar((c, u) -> List.of(new Serie(RECIFE, null, null, List.of())), evento).estado())
                .isEqualTo(Estado.SEM_DADOS);
        assertThat(executar((c, u) -> List.of(serie(COLETA.minus(12, ChronoUnit.HOURS), false)), evento).estado())
                .isEqualTo(Estado.DESATUALIZADA);
        assertThat(executar((c, u) -> { throw new PrevisaoHorariaPort.LeituraIndisponivel("teste"); }, evento).estado())
                .isEqualTo(Estado.INDISPONIVEL);
        assertThat(new ConsultarPrevisaoEventoUseCase(porta, false, 12).executar(evento, AGORA)).isNull();
    }

    private static PrevisaoEvento executar(PrevisaoHorariaPort porta, Evento evento) {
        return new ConsultarPrevisaoEventoUseCase(porta, true, 12).executar(evento, AGORA);
    }

    private static Serie serie(Instant coleta, boolean chuvaAusente) {
        var horas = IntStream.rangeClosed(0, 48)
                .mapToObj(i -> new Hora(MEIA_NOITE.plus(i, ChronoUnit.HOURS), (double) i,
                        chuvaAusente && i == 15 ? null : 0.0, i == 14 ? 100.0 : i == 16 ? 80.0 : 10.0))
                .toList();
        return new Serie(RECIFE, "Open-Meteo", coleta, horas);
    }

    private static Evento feira(String cidade, LocalDate de, LocalDate ate, String inicio, String fim, double lat) {
        return new Evento(1L, "feira", "Feira", "feira", "Associação", "Feira de artesanato",
                StatusAprovacao.APROVADO, StatusPublicacao.PUBLICADO, de, ate,
                inicio == null ? null : LocalTime.parse(inicio), fim == null ? null : LocalTime.parse(fim),
                "Gratuita", cidade, "Rua do Bom Jesus", "Bairro do Recife", lat, -34.87,
                "Texto de divulgação", "Texto de horário", List.of(), List.of());
    }
}
