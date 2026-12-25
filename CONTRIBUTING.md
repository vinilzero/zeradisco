# Contribuindo com o ZeraDisco

Obrigado pelo interesse! O ZeraDisco é um app Android pequeno, em Kotlin
sem Gradle, feito para registrar discografias ouvidas e conquistar Discos de
Ouro e Platinas.

Toda contribuição chega como proposta — issue para bugs e sugestões, pull
request para código — e só entra no repositório depois de revisão e
aprovação. Ninguém precisa (nem deve) enviar dados pessoais, senhas ou
tokens em issues e pull requests.

## Antes de começar

- Compile o projeto: JDK 17 + Android SDK (build-tools 34, platform 34) e
  `./build.sh` (veja o README). O APK sai em `build/ZeraDisco.apk`.
- Nunca versione keystore, senhas, tokens, dados pessoais ou capas baixadas —
  o `.gitignore` já cobre isso; confira com `git status` antes do commit.

## Como contribuir

1. Abra uma **issue** descrevendo o problema ou a ideia (print ajuda muito).
2. Faça um fork, crie uma branch curta (`fix/...`, `feat/...`) e implemente.
3. Mantenha o estilo do código existente e textos da interface em português.
4. Não quebre a compatibilidade dos dados locais (`registro.json`): campos
   novos devem ser opcionais, e a sincronização nunca desmarca faixas.
5. Compile, instale por cima da versão anterior e confirme que os dados e
   conquistas continuam lá.
6. Abra o **pull request** explicando o que mudou e como testou.

## Boas primeiras contribuições

- Melhorias de interface e acessibilidade.
- Novas fontes de discografia/capas ou tratamento de erros das APIs.
- Testes e documentação.
