# IAM no Coolify

Na criação do recurso pelo GitHub App, selecione a branch com o Dockerfile, **Dockerfile** como build pack, **/** como base e **/Dockerfile** como caminho. Em General, use **8080** em Ports Exposes e deixe Ports Mappings vazio. Configure o domínio HTTPS e o health check em `/actuator/health` na porta interna 8080.

Configure as variáveis em runtime:

| Variável | Valor |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | `coolify` |
| `IAM_TRUSTED_PROXY_REGEX` | Expressão regular Java que casa exatamente com o IP do proxy visto pelo Tomcat. Para um único IP hipotético, `^172[.]20[.]0[.]2$`. Use o endereço real e estável do proxy na rede do IAM. |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | PostgreSQL do ambiente. A URL segue o formato JDBC `jdbc:postgresql://host:5432/database`. |
| `SPRING_DATA_REDIS_HOST`, `SPRING_DATA_REDIS_PORT`, `SPRING_DATA_REDIS_PASSWORD` | Redis do ambiente. O indicador de saúde consulta esse serviço. Configure a senha quando o Redis exigir autenticação. |
| `JWT_PRIVATE_KEY_FILE` | Caminho do PEM RSA PKCS#8 montado em runtime, legível pelo UID 10001. |
| `APP_BASE_URL` | URL HTTPS pública do IAM. |
| `AUTH_ALLOWED_ORIGINS` | Origens HTTPS autorizadas do frontend, separadas por vírgula. |
| `AUTH_REQUIRE_HTTPS` | `true` |

Use uma rede em que o proxy alcance o IAM e mantenha a porta 8080 sem publicação externa. O proxy deve reconstruir `X-Forwarded-Proto` e `X-Forwarded-For` a partir da conexão recebida e descartar os valores enviados por clientes externos. Use apenas o IP do proxy imediato na expressão. Se o IP mudar, atualize a variável e recrie o contêiner. Sem uma expressão configurada, o perfil ignora cabeçalhos encaminhados de todas as origens.

No deploy, confira saúde e migrações com o PostgreSQL do ambiente de homologação. Pelo domínio HTTPS, valide login e renovação, incluindo o atributo `Secure` do cookie. Confira que HTTP é redirecionado pelo proxy e que um cliente externo não consegue alterar o protocolo reconhecido pelo IAM enviando `X-Forwarded-Proto`.
