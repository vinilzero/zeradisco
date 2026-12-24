# 💿 ZeraDisco

Aplicativo Android para **zerar discografias**: registre os álbuns que você já
ouviu, acompanhe a porcentagem de cada banda e conquiste troféus no caminho —
sem repetir álbum e sem perder o fio de onde parou.

> Package `br.com.primecell.registrodealbuns` (mantido por compatibilidade de
> atualização) • Android 8.0+ (API 26) • Java nativo, sem Gradle • Licença MIT

## Recursos

- **Registro por banda e álbum** — discografia em ordem, faixas marcáveis,
  porcentagem da banda e do álbum, e a "próxima faixa" sempre visível.
- **🥇 Disco de Ouro** — conquista ao ouvir 100% de um álbum, com ícone de
  disco de vinil dourado.
- **🏆 Platina** — conquista máxima ao completar 100% da discografia de uma
  banda, com ícone de taça prateada, celebração (raios e confete) e replay ao
  tocar numa conquista na aba de troféus.
- **📤 Compartilhar conquista** — na Sala de Troféus e na celebração, gera uma
  imagem-card da conquista (capa, nome e data) e compartilha **somente a
  imagem**, sem link nem texto junto.
- **Busca automática de banda** — ao adicionar, importa álbuns de estúdio,
  faixas e capas das APIs públicas MusicBrainz/Cover Art Archive, iTunes e
  Deezer (sem chave). Cadastro manual continua disponível.
- **Sincronização com o ListenBrainz** — informe só o seu nome de usuário; o
  app lê o histórico público de escutas e marca as faixas ouvidas
  automaticamente (nunca desmarca — e faixa desmarcada à mão não é remarcada
  pelo sync). Roda ao abrir e a cada 5 minutos com o
  app aberto (desligável nas configurações, onde também fica o botão manual).
- **Descobertas** — artista fora do registro com **5 ou mais músicas
  distintas** ouvidas aparece na seção **Descobertas** do **Início** (sempre
  visível, com aviso quando está vazia) para você decidir se adiciona
  (música avulsa não vira sugestão; ignorar é lembrado; homônimo de outro
  artista não é importado sem confirmação pela sobreposição de faixas).
- **Menu inferior** — **Início** (anel da coleção, card "Continue de onde
  parou", Sala de Troféus resumida com medalha de Platina, próximo troféu e
  Descobertas), **Bandas**, **Conquistas** (Sala de Troféus completa, com prateleira resumida por banda: toque no artista para ampliar as conquistas dele) e
  **Perfil** (só estatísticas: músicas ouvidas no total pelo ListenBrainz,
  faixas marcadas, gênero/banda/álbum/música mais ouvidos e progresso por
  banda). Sem abas em cima; configurações ficam na engrenagem. Deslize o
  dedo ou toque no menu para trocar, no visual roxo escuro e dourado, com ícones desenhados no próprio app
  (sem emojis) e medalha de Platina com louros, coroa e faixa.
- **▶ Play por faixa** — cada música tem botão de play separado que abre a
  busca banda + música no seu serviço (ArchiveTune por padrão; YouTube Music
  ou Spotify em Configurações → Onde ouvir), sem marcar nada.
- **Capas e discografia automáticas** — ao adicionar um artista, a
  discografia de estúdio completa entra logo (MusicBrainz paginado, iTunes
  como reserva, sem sufixo de reedição no nome e sem duplicar edição). Ao
  abrir e na sincronização, o app completa capas, imagens e faixas faltantes,
  álbuns novos e banda que ficou parcial (só lançamento posterior ao mais
  novo entra sozinho numa banda completa; homônimo de outro artista não
  entra; item removido à mão não volta).
- **Backup** — exportar/importar o registro em JSON (inclui itens removidos,
  serviço de streaming e sincronização automática; arquivo inválido não
  altera o registro).
- **Confirmações** — remover uma banda e apagar os dados pedem confirmação
  Sim/Não antes; em Configurações → Sobre você vê a versão e o resumo do
  registro (bandas, álbuns, faixas e conquistas).
- **Local e leve** — dados salvos só no aparelho, sem login e sem anúncios.
  Única permissão: `INTERNET` (sincronização e APIs de música).

## Como conectar (ArchiveTune → ListenBrainz → ZeraDisco)

A marcação automática funciona em três passos: o **ArchiveTune** (player)
registra o que você ouve no **ListenBrainz** (histórico público de escutas),
e o **ZeraDisco** lê esse histórico para marcar as faixas nos álbuns.

1. **Crie uma conta no ListenBrainz** em <https://listenbrainz.org> e
   confirme o e-mail. Dica: use um nome de usuário que não te identifique
   (veja o aviso de privacidade abaixo).
2. **Pegue o seu token** na página de configurações da conta:
   <https://listenbrainz.org/settings> (campo "User token").
3. **Cole o token no ArchiveTune**: abra o ArchiveTune, vá em
   **Configurações → Integrações → ListenBrainz**, cole o token e ative a
   sincronização. A partir daí, cada música ouvida até o fim (ou mais da
   metade) é registrada no seu histórico.
4. **Coloque só o nome de usuário no ZeraDisco**: abra as configurações do
   ZeraDisco (engrenagem), informe o seu nome de usuário do ListenBrainz e
   toque em sincronizar. O app marca as faixas ouvidas nos álbuns — e nunca
   desmarca nada.

### Alternativa: Spotify

Quem ouve pelo **Spotify** não precisa do ArchiveTune: no site do
ListenBrainz, vá em **Configurações → Conectar serviços** e conecte sua
conta do Spotify. A partir daí, o que você ouvir no Spotify também cai no
seu histórico do ListenBrainz, e o ZeraDisco marca as faixas do mesmo jeito
(só o nome de usuário no app). Dois cuidados: a conexão só registra escutas
**da conexão para frente** (não importa o passado automaticamente) e ela
**vence a cada seis meses** — é só reconectar quando o ListenBrainz avisar.
Já o **YouTube Music** oficial não tem conexão direta com o ListenBrainz; é
para isso que serve o ArchiveTune, que toca o catálogo dele e registra as
escutas.

> ⚠️ **Privacidade:** o histórico de escutas do ListenBrainz é **público** —
> qualquer pessoa que saiba seu nome de usuário pode ver o que e quando você
> ouviu. O **token nunca vai no ZeraDisco** (aqui entra só o nome de usuário)
> e **nunca deve ser compartilhado**: quem tiver o token pode registrar
> escutas falsas na sua conta.

## Privacidade

- O **token do ListenBrainz nunca entra neste aplicativo**. Ele fica só no
  seu player (ex.: ArchiveTune), que é quem registra as escutas. Aqui basta o
  nome de usuário, porque a leitura do histórico é pública.
- Atenção: escutas no ListenBrainz são **públicas por desenho** — qualquer
  pessoa que saiba seu nome de usuário vê o que e quando você ouviu. Use um
  nome de usuário que não te identifique, se isso importar para você.
- As APIs de capas/discografia recebem apenas o nome da banda/álbum buscado.
- Desinstalar o app apaga o registro local; use o backup JSON para migrar.

## Como compilar

Requisitos: **JDK 17** e **Android SDK** com `build-tools 34` e
`platforms/android-34`.

```bash
export ANDROID_SDK_ROOT=/caminho/do/seu/android-sdk
OUT_APK=build/ZeraDisco-v1.13.apk ./build.sh   # APK com a versão no nome
```

Assinatura: copie `keystore.properties.example` para `keystore.properties`
(ignorado pelo git) e aponte para a sua keystore. Sem esse arquivo, o script
gera uma keystore de desenvolvimento local. **Nunca versione a keystore nem
senhas** — e guarde a chave de lançamento: atualizações por cima só instalam
se assinadas com a mesma chave.

O registro inicial de exemplo é genérico (`SeedData.java.example`); o
`SeedData.java` real é local e ignorado pelo git, para dados pessoais nunca
irem para o repositório. Capas baixadas também ficam fora do git (direitos de
terceiros); o app as busca em uso e guarda em cache local.

## Instalar

Envie o APK para o celular (o arquivo leva a versão no nome, por exemplo
`ZeraDisco-v1.13.apk`; a compilação pública limpa usa o sufixo `-publico`),
toque no arquivo e confirme (permita "instalar aplicativos desconhecidos"
se o Android pedir). Na primeira abertura, escolha
o registro de exemplo ou comece do zero. Atualizações instalam **por cima**,
sem desinstalar, preservando os dados.

## Contribuir

Veja [CONTRIBUTING.md](CONTRIBUTING.md). Ideias, correções e melhorias de
interface são bem-vindas — abra uma issue ou um pull request.

## Licença

[MIT](LICENSE). Capas de álbuns e fotos de bandas pertencem aos respectivos
detentores de direitos e não fazem parte deste repositório.
