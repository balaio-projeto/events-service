package br.com.balaio.events.event.application.usecase;

import br.com.balaio.events.event.application.port.PrevisaoHorariaPort;
import br.com.balaio.events.event.application.port.PrevisaoHorariaPort.Hora;
import br.com.balaio.events.event.application.port.PrevisaoHorariaPort.Serie;
import br.com.balaio.events.event.application.usecase.PrevisaoEvento.Dia;
import br.com.balaio.events.event.application.usecase.PrevisaoEvento.Estado;
import br.com.balaio.events.event.domain.Evento;
import br.com.balaio.events.event.domain.service.CalculadoraDistancia;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

@Service
public class ConsultarPrevisaoEventoUseCase {
    private static final Logger LOG = LoggerFactory.getLogger(ConsultarPrevisaoEventoUseCase.class);
    private static final Pattern UF_FINAL = Pattern.compile(
            "(?:\\s*[,/–-]\\s*|\\s*\\(\\s*|\\s+)"
            + "(ac|al|ap|am|ba|ce|df|es|go|ma|mt|ms|mg|pa|pb|pr|pe|pi|rj|rn|rs|ro|rr|sc|sp|se|to)\\s*\\)?$"
    );
    private static final Duration HORA = Duration.ofHours(1);

    private final PrevisaoHorariaPort porta;
    private final boolean habilitada;
    private final Duration validade;

    public ConsultarPrevisaoEventoUseCase(PrevisaoHorariaPort porta,
            @Value("${balaio.previsao.habilitada}") boolean habilitada,
            @Value("${balaio.previsao.validade-horas}") int validadeHoras) {
        this.porta = porta;
        this.habilitada = habilitada;
        this.validade = Duration.ofHours(Math.max(1, validadeHoras));
    }

    public PrevisaoEvento executar(Evento evento) {
        return executar(evento, Clock.systemUTC());
    }

    PrevisaoEvento executar(Evento evento, Clock relogio) {
        if (!habilitada) {
            return null;
        }
        if (evento.dataInicio() == null) {
            return PrevisaoEvento.semSerie(Estado.SEM_DATA);
        }

        String cidade = normalizar(evento.cidade());
        var ufCidade = UF_FINAL.matcher(cidade);
        var ufEndereco = UF_FINAL.matcher(normalizar(evento.endereco()));
        String uf = null;
        if (ufCidade.find()) {
            uf = ufCidade.group(1);
            cidade = cidade.substring(0, ufCidade.start()).strip();
        } else if (ufEndereco.find()) {
            uf = ufEndereco.group(1);
        }
        var ufConsulta = uf == null ? null : uf.toUpperCase(Locale.ROOT);

        try {
            var serie = porta.buscar(cidade, ufConsulta).stream()
                    .filter(candidata -> distancia(evento, candidata) <= candidata.ponto().raioKm())
                    .min(Comparator.comparingDouble(candidata -> distancia(evento, candidata)));
            if (serie.isEmpty()) {
                return PrevisaoEvento.semSerie(Estado.SEM_COBERTURA);
            }
            return resumir(evento, serie.get(), relogio.instant());
        } catch (PrevisaoHorariaPort.LeituraIndisponivel falha) {
            LOG.warn("Previsão indisponível para evento {} ({})", evento.slug(), falha.getMessage());
            return PrevisaoEvento.semSerie(Estado.INDISPONIVEL);
        }
    }

    private PrevisaoEvento resumir(Evento evento, Serie serie, Instant agora) {
        ZoneId fuso = serie.ponto().fuso();
        boolean diario = evento.horarioInicio() == null || evento.horarioFim() == null
                || !evento.horarioInicio().isBefore(evento.horarioFim());
        Estado estado;
        List<Dia> dias = new ArrayList<>();

        if (serie.horas().isEmpty()) {
            estado = Estado.SEM_DADOS;
        } else if (serie.coletadoEm().plus(validade).isBefore(agora)) {
            estado = Estado.DESATUALIZADA;
        } else {
            Instant inicioLote = serie.horas().getFirst().instante();
            Instant fimLote = serie.horas().getLast().instante();
            LocalDate primeira = inicioLote.atZone(fuso).toLocalDate();
            LocalDate ultima = fimLote.atZone(fuso).toLocalDate();
            LocalDate data = evento.dataInicio().isAfter(primeira) ? evento.dataInicio() : primeira;
            for (; !data.isAfter(evento.dataFim()) && !data.isAfter(ultima); data = data.plusDays(1)) {
                Instant inicio = diario ? data.atStartOfDay(fuso).toInstant()
                        : data.atTime(evento.horarioInicio()).atZone(fuso).toInstant();
                Instant fim = diario ? data.plusDays(1).atStartOfDay(fuso).toInstant()
                        : data.atTime(evento.horarioFim()).atZone(fuso).toInstant();
                Instant de = inicio.isBefore(inicioLote) ? inicioLote : inicio;
                Instant ate = fim.isAfter(fimLote) ? fimLote : fim;
                if (de.isBefore(ate)) {
                    dias.add(resumirDia(serie.horas(), data, de, ate, !de.equals(inicio) || !ate.equals(fim)));
                }
            }
            if (dias.isEmpty()) {
                estado = Estado.FORA_DA_JANELA;
            } else {
                long diasSolicitados = ChronoUnit.DAYS.between(evento.dataInicio(), evento.dataFim()) + 1;
                estado = dias.size() < diasSolicitados || dias.stream().anyMatch(Dia::parcial)
                        ? Estado.PARCIAL : Estado.DISPONIVEL;
            }
        }
        return new PrevisaoEvento(estado, serie.ponto().id(), fuso.getId(), serie.fonte(),
                serie.coletadoEm(), diario, List.copyOf(dias));
    }

    private static Dia resumirDia(List<Hora> horas, LocalDate data, Instant inicio, Instant fim,
                                  boolean cortadoPelaJanela) {
        var amostrasTemperatura = horas.stream()
                .filter(hora -> !hora.instante().isBefore(inicio) && hora.instante().isBefore(fim))
                .map(Hora::temperaturaC).filter(Objects::nonNull).toList();
        // O carimbo de chuva é o fim da hora anterior. Só entram horas inteiras no recorte.
        var horasInteiras = horas.stream()
                .filter(hora -> !hora.instante().minus(HORA).isBefore(inicio) && !hora.instante().isAfter(fim))
                .toList();
        var pico = horasInteiras.stream().filter(hora -> hora.probabilidadePct() != null)
                .max(Comparator.comparingDouble(Hora::probabilidadePct)
                        .thenComparing(Hora::instante, Comparator.reverseOrder()));

        boolean cheias = !horasInteiras.isEmpty()
                && inicio.equals(inicio.truncatedTo(ChronoUnit.HOURS))
                && fim.equals(fim.truncatedTo(ChronoUnit.HOURS))
                && horasInteiras.size() == Duration.between(inicio, fim).toHours();
        boolean chuvaCompleta = cheias && horasInteiras.stream().allMatch(hora -> hora.precipitacaoMm() != null);
        Double acumulado = null;
        if (chuvaCompleta && !cortadoPelaJanela) {
            acumulado = horasInteiras.stream().mapToDouble(Hora::precipitacaoMm).sum();
        }
        boolean parcial = cortadoPelaJanela || !chuvaCompleta || amostrasTemperatura.size() != horasInteiras.size()
                || horasInteiras.stream().anyMatch(hora -> hora.probabilidadePct() == null);

        return new Dia(data, inicio, fim,
                amostrasTemperatura.stream().min(Double::compare).orElse(null),
                amostrasTemperatura.stream().max(Double::compare).orElse(null), acumulado,
                pico.map(Hora::probabilidadePct).orElse(null), pico.map(Hora::instante).orElse(null), parcial);
    }

    private static double distancia(Evento evento, Serie serie) {
        return CalculadoraDistancia.calcular(evento.latitude(), evento.longitude(),
                serie.ponto().latitude(), serie.ponto().longitude());
    }

    private static String normalizar(String texto) {
        return Normalizer.normalize(Objects.toString(texto, ""), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
