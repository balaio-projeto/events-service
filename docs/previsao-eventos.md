# Previsão no detalhe público

GET /api/v1/eventos/{slug} pode trazer dados.previsao. O campo é omitido quando EVENTOS_PREVISAO_HABILITADA=false (padrão). A listagem e as respostas de moderação não recebem o campo.

Estados de previsão:

| Estado | Interpretação |
| --- | --- |
| DISPONIVEL | Todos os dias e métricas do recorte têm dados. |
| PARCIAL | Parte da agenda, bordas fracionadas ou alguma medição ficou sem cobertura. |
| FORA_DA_JANELA | Nenhum dia/hora informado cruza o lote atual. |
| SEM_COBERTURA | Município, UF quando disponível ou distância estão fora do cadastro regional. |
| DESATUALIZADA | A idade da coleta excedeu a validade configurada. |
| SEM_DATA | A agenda não tem datas estruturadas. |
| SEM_DADOS | O ponto ainda não recebeu um lote válido. |
| INDISPONIVEL | A conexão ou a leitura da prata falhou. |

Os carimbos são instantes ISO 8601 em UTC, com campo fuso IANA para exibição. A previsão usa a agenda diária quando o par de horários é válido e retorna resumoDiario quando só as datas são utilizáveis. A temperatura é instantânea, em °C. As métricas de precipitação representam a hora anterior ao carimbo da fonte. O volume em mm exige horas inteiras presentes para todo o recorte diário, com nulos preservados. O maior percentual é de uma hora integral e fimHoraProbabilidadeMax é o carimbo que encerra essa hora.

As variáveis estão em .env.example. Configure uma credencial exclusiva de leitura da view previsao.leitura_horaria_v1 no Neon da disciplina. A conexão JDBC de previsão é separada e aberta sob demanda. Flyway continua usando o datasource do PostgreSQL de eventos.
