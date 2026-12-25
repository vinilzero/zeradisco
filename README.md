# ZeraDisco

Registro de discografias ouvidas: você adiciona os artistas que quer
acompanhar, marca as faixas ouvidas e conquista **Disco de Ouro** por álbum
completo e **Platina** ao completar 100% da discografia de uma banda.

O registro **nasce vazio** — nenhum artista pré-carregado. Você seleciona
os artistas manualmente pela busca e a discografia completa (álbuns de estúdio + EPs oficiais; ao vivo, acústico, coletânea, single, remix, bootleg e especiais fora)
entra de uma vez, com capas e faixas (iTunes, Deezer, MusicBrainz e
Cover Art Archive). Quem decide o que entra é o **tipo oficial do
lançamento** (MusicBrainz primary/secondary type e Deezer record_type),
não o nome do álbum.

## O que ele faz

- **Início**: anel da coleção, "Continue de onde parou", Sala de Troféus
  resumida, próximo troféu e **Descobertas** — artista fora do registro com
  5 ou mais músicas diferentes ouvidas aparece ali para você decidir se
  adiciona (nada entra sozinho; ignorar é lembrado).
- **Bandas**: lista com porcentagem e conquistas resumidas por artista;
  tocar abre os álbuns, tocar no álbum abre as faixas.
- **Conquistas**: Platina em destaque, próximo troféu, Discos de Ouro
  recentes e prateleira resumida por banda (toca e amplia no lugar).
- **Perfil**: só estatísticas — músicas ouvidas, tempo ouvindo, gênero,
  banda/álbum/música mais ouvidos e progresso por banda.
- Botão de **play** em cada faixa abre a música no seu serviço de
  streaming (ArchiveTune, YouTube Music ou Spotify), sem marcar nada.
  Tocar na faixa marca/desmarca como ouvida.
- Capas e discografia se completam **automaticamente** ao adicionar
  artistas e na sincronização (botão manual de reserva nas configurações).
- Compartilhar conquista envia **só a imagem**.
- Confirmação Sim/Não para remover banda e apagar dados.
- Backup exportável/importável em JSON (validação estrita, confirmação antes
  de substituir, cópia de segurança e capas incluídas).

## Sincronização (ListenBrainz ou Libre.fm)

Nas configurações você escolhe a fonte do histórico. As duas são grátis e
de código aberto:

### Opção 1 — ListenBrainz

1. Crie a conta em <https://listenbrainz.org> (use um nome de usuário que
   não identifique você; o histórico é público).
2. Pegue o token em <https://listenbrainz.org/settings/>.
3. No **ArchiveTune**: Configurações → Integrações → ListenBrainz, cole o
   token e ligue a chave. O token fica **só** no ArchiveTune.
4. No **ZeraDisco**: Configurações → Sincronização → ListenBrainz, coloque
   só o seu usuário e toque em "Salvar e sincronizar agora".

### Opção 2 — Libre.fm

1. Crie a conta em <https://libre.fm> (grátis, código aberto — GNU FM).
2. No **ArchiveTune**: Configurações → Integrações → Libre.fm, entre com a
   mesma conta e ligue o envio.
3. No **ZeraDisco**: Configurações → Sincronização → Libre.fm, coloque só o
   seu usuário e toque em "Salvar e sincronizar agora". Não precisa de
   chave de API.

> **E o Last.fm?** Desde 01/12/2026, criar uma chave de API do Last.fm
> exige assinatura Pro paga. Por isso o ZeraDisco usa ListenBrainz ou
> Libre.fm, que continuam grátis.

A sincronização marca as faixas ouvidas (nunca desmarca; faixa desmarcada
à mão não é remarcada), alimenta as Descobertas e as estatísticas do
Perfil. Ela roda ao abrir o app e a cada 5 minutos com ele aberto
(desligável nas configurações). Só entram as escutas feitas **depois** de
ligar a fonte no ArchiveTune — o histórico antigo do player não é enviado.

Também dá para ouvir no Spotify e registrar: em
<https://listenbrainz.org/settings/> → "Connect services", conecte o
Spotify e as músicas passam a entrar no histórico do ListenBrainz (a
conexão expira a cada seis meses e precisa ser refeita).

## Privacidade

- ListenBrainz e Libre.fm têm histórico **público por padrão**. Use um nome
  de usuário que não identifique você, sem nome real, foto ou cidade.
- Token/senha nunca entram no ZeraDisco nem devem ser compartilhados.
- Os dados do registro ficam só no seu celular (JSON local). As consultas
  de capas/discografia enviam apenas o nome da banda/álbum.

## Compilar

Requisitos: JDK 17, Android SDK (build-tools 34, platform android-34) e o
compilador Kotlin (`kotlinc`, testado com 1.9.24). Sem Gradle:

```bash
./build.sh
```

O APK sai em `build/ZeraDisco.apk`. Para assinar com a sua chave, copie
`keystore.properties.example` para `keystore.properties` (ignorado pelo
git) e ajuste. **Nunca versione a keystore nem as senhas.**

## Contribua

Quem se interessar pode contribuir! Achou um bug ou tem uma sugestão?
Abra uma **issue** descrevendo o problema ou a ideia. Quer mandar código?
Faça um fork e abra um **pull request** com a sua proposta.

Nada entra direto no repositório: toda contribuição chega como proposta
(issue ou pull request) e só é incorporada depois de revisão e aprovação.
O passo a passo está em [CONTRIBUTING.md](CONTRIBUTING.md).

## Licença

MIT — veja [LICENSE](LICENSE).

## Testes

`./tests/run.sh` roda a suíte (360 verificações) sem rede: fixtures e
stubs ficam no repositório em `tests/`.
