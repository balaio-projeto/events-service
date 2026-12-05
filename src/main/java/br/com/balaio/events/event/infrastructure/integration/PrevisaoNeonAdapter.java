package br.com.balaio.events.event.infrastructure.integration;

import br.com.balaio.events.event.application.port.PrevisaoHorariaPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Properties;

@Component
public class PrevisaoNeonAdapter implements PrevisaoHorariaPort {
    private static final String CONSULTA = """
            SELECT ponto_id, latitude, longitude, raio_km, fuso, fonte, coletado_em,
                   instante, temperatura_c, precipitacao_mm, probabilidade_pct
            FROM previsao.leitura_horaria_v1
            WHERE municipio = ? AND (CAST(? AS text) IS NULL OR uf = ?)
            ORDER BY ponto_id, instante
            """;

    private final String url;
    private final String usuario;
    private final String senha;
    private final int limiteSegundos;

    public PrevisaoNeonAdapter(
            @Value("${balaio.previsao.jdbc-url}") String url,
            @Value("${balaio.previsao.usuario}") String usuario,
            @Value("${balaio.previsao.senha}") String senha,
            @Value("${balaio.previsao.timeout-segundos}") int limiteSegundos) {
        this.url = url;
        this.usuario = usuario;
        this.senha = senha;
        this.limiteSegundos = Math.max(1, limiteSegundos);
    }

    @Override
    public List<Serie> buscar(String municipio, String uf) {
        if (url.isBlank() || usuario.isBlank() || senha.isBlank()) {
            throw new LeituraIndisponivel("configuração incompleta");
        }

        var propriedades = new Properties();
        propriedades.setProperty("user", usuario);
        propriedades.setProperty("password", senha);
        propriedades.setProperty("connectTimeout", Integer.toString(limiteSegundos));
        propriedades.setProperty("loginTimeout", Integer.toString(limiteSegundos));
        propriedades.setProperty("socketTimeout", Integer.toString(limiteSegundos));
        propriedades.setProperty("cancelSignalTimeout", Integer.toString(limiteSegundos));
        propriedades.setProperty("readOnly", "true");
        propriedades.setProperty("readOnlyMode", "always");

        try (var conexao = DriverManager.getConnection(url, propriedades);
             var consulta = conexao.prepareStatement(CONSULTA)) {
            consulta.setQueryTimeout(limiteSegundos);
            consulta.setString(1, municipio);
            consulta.setString(2, uf);
            consulta.setString(3, uf);
            var series = new LinkedHashMap<String, Serie>();

            try (var linhas = consulta.executeQuery()) {
                while (linhas.next()) {
                    String id = linhas.getString("ponto_id");
                    Serie serie = series.get(id);
                    if (serie == null) {
                        var ponto = new Ponto(id, linhas.getDouble("latitude"), linhas.getDouble("longitude"),
                                linhas.getDouble("raio_km"), ZoneId.of(linhas.getString("fuso")));
                        serie = new Serie(ponto, linhas.getString("fonte"),
                                instante(linhas, "coletado_em"), new ArrayList<>());
                        series.put(id, serie);
                    }
                    Instant instante = instante(linhas, "instante");
                    if (instante != null) {
                        serie.horas().add(new Hora(instante, linhas.getObject("temperatura_c", Double.class),
                                linhas.getObject("precipitacao_mm", Double.class),
                                linhas.getObject("probabilidade_pct", Double.class)));
                    }
                }
            }
            return List.copyOf(series.values());
        } catch (SQLException falha) {
            throw new LeituraIndisponivel("SQLState=" + falha.getSQLState());
        } catch (DateTimeException falha) {
            throw new LeituraIndisponivel("fuso inválido na prata");
        }
    }

    private static Instant instante(ResultSet linhas, String coluna) throws SQLException {
        var valor = linhas.getObject(coluna, OffsetDateTime.class);
        return valor == null ? null : valor.toInstant();
    }
}
