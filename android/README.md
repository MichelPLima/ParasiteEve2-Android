# Parasite Eve II para Android

*Unofficial Android port of [PE2PC](https://github.com/Snaity-CORE/pe2-pc-port), the native port of Parasite Eve II. Bring your
own discs (USA, both). Android 10+, any phone or handheld that still runs 32-bit apps.*

Port não oficial do **PE2PC**, de Snaity, para Android. O jogo roda nativo, a partir do código descompilado por
[GabeRealB](https://github.com/GabeRealB/parasite-eve-2-decomp) e colaboradores: não é emulação. O app não leva disco nem dado
do jogo; cada pessoa usa os próprios.

## Usar

1. **Importar jogo**: escolha os dois discos do seu *Parasite Eve II (USA)*, juntos ou um de cada vez, em `.chd`, `.bin`,
   `.pbp` (pode ter os dois discos no mesmo arquivo) ou `.zip`. O app reconhece qual é o 1 e qual é o 2.
2. **Jogar**.

**Em português:** importe os discos já traduzidos. A tradução é do
[Gledson999](https://www.romhacking.net/translations/6863/) e não vem no app. Com eles, ou num aparelho em pt-BR, o menu de
pausa do PE2PC também fica em português.

- Menu de pausa (vídeo, controles, qualidade de vida, trapaças, mods): **Voltar**, **Start+Select** ou **☰** na tela. Segurar
  Voltar ou ☰ pergunta se quer sair.
- Os controles de toque somem quando um controle físico é usado e voltam ao tocar na tela.
- **Tela larga 16:9** (experimental) e movimento moderno, relativo à câmera, vêm desligados: ligue em Opções.
- **Adicionar mod** instala mods do PE2PC em `.zip`. Ligue e desligue em Opções, Mods.
- Saves, opções e log: `Android/data/io.github.michelplima.parasiteeve2/files/` (o cartão de memória é
  `memcards/pe2_card1.mcd`). **Desinstalar o app apaga essa pasta.**

## Limites

- **Só em aparelhos que rodam apps de 32 bits.** O jogo descompilado guarda ponteiros de 32 bits do PlayStation na própria
  memória. Alguns aparelhos recentes (Pixel 7 em diante e outros só de 64 bits) não instalam o app.
- Teclado físico, Discord e o importador de idiomas europeus do PE2PC não existem aqui.
- Nos filmes e na abertura o menu de pausa não abre: Voltar pergunta se quer sair.

## Como funciona no Android

| Assunto | Solução |
|---|---|
| Endereços fixos do PlayStation | A RAM fica em `0x80000000`, como no console. O Android recusa bibliotecas com esses endereços soltos no código, então `tools/build_game_arm.py` os troca por constantes no código intermediário do LLVM |
| Scratchpad (`0x1F800000`) | Fica em `0x7F800000`: o endereço do console é do heap do Java |
| Primeiros 64 KB da memória | O Android não deixa mapear. Um tratador de sinal executa esses acessos na RAM (`native/c/crash.c`) |
| Entradas das funções nas imagens do jogo | Um desvio ARM de 4 bytes para uma ilha próxima, que segue para a função (`native/c/memory.c`) |
| Interrupções | Um sinal para a thread do jogo, no lugar de `SuspendThread` (`native/c/crash.c`) |
| Janela, controle, som e chamadas do Windows | Bibliotecas pequenas com os mesmos nomes (`native/shims/`), para usar os módulos do PE2PC sem mudá-los |

As mudanças nos arquivos do PE2PC são poucas: `git diff upstream/main -- crates port`. A maioria vale só para Android ou ARM;
duas valem para todos (a espera pelos quadros dos filmes e pelas respostas do disco em aparelho lento). O código do jogo fica no
submódulo como veio: a única correção nele é aplicada numa cópia ao compilar (`FIXES` em `tools/build_game_arm.py`).

## De onde vem cada parte

| Parte | Origem |
|---|---|
| O jogo nativo: vídeo, som, tela larga, mods, opções | [PE2PC](https://github.com/Snaity-CORE/pe2-pc-port), de Snaity (CC0 1.0) |
| Código do jogo | [parasite-eve-2-decomp](https://github.com/GabeRealB/parasite-eve-2-decomp), de GabeRealB e colaboradores (CC0 1.0) |
| A ideia do port | [Parasite Eve 2 HD Remaster](https://github.com/faligame/Parasite-Eve-2-HD-Remaster), de faligame. O código dele não é público, e nada dele está aqui |
| Tradução PT-BR | [Gledson999](https://www.romhacking.net/translations/6863/), nos discos de quem joga |
| App, runtime ARM e ligação com o Android | `android/` (CC0 1.0) |

As licenças de tudo que vai no APK estão em `licencas/` e dentro dele, em `assets/licencas`.

## Compilar

Precisa de: Android SDK 36, NDK 28.2.13676358, JDK 17+, Python 3.11+ e Rust com `rustup target add armv7-linux-androideabi`.
Os discos não são necessários.

```
git submodule update --init
python android/tools/build_game_arm.py    # o código do jogo: build/android/game/libpe2game.a
python android/tools/build_native.py      # a biblioteca do app: libpe2.so
cd android && ./gradlew assembleRelease
```

Ao mudar as dependências do Rust, refaça os avisos com `python android/tools/avisos.py`.

O APK é assinado com a chave de debug do PC (`~/.android/debug.keystore`). **Guarde uma cópia dela:** com outra chave, o
Android não atualiza o app já instalado, e desinstalar apaga os saves.

Para depurar, `pe2.env` na pasta de dados do app aceita as variáveis `PE2_*` do PE2PC, uma por linha (por exemplo
`PE2_TRACE=fps`).

## Atualização pelo app

Ao abrir, o launcher pergunta ao GitHub (`releases/latest`) se há versão nova e avisa. O download só começa quando a pessoa
escolhe **Atualizar agora**; o app confere o SHA-256 publicado e entrega o APK ao instalador do Android. Para publicar: suba
`versionCode` e `versionName` em `app/build.gradle.kts` e crie um release normal, com a tag `v<versão>` e um único `.apk`.
