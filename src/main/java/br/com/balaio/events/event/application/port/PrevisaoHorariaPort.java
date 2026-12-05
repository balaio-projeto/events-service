package br.com.balaio.events.event.application.port;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

public interface PrevisaoHorariaPort {
    List<Serie> buscar(String municipio, String uf);

    record Ponto(String id, double latitude, double longitude, double raioKm, ZoneId fuso) {}

    record Hora(Instant instante, Double temperaturaC, Double precipitacaoMm, Double probabilidadePct) {}

    record Serie(Ponto ponto, String fonte, Instant coletadoEm, List<Hora> horas) {}

    class LeituraIndisponivel extends RuntimeException {
        public LeituraIndisponivel(String motivo) {
            super(motivo);
        }
    }
}
