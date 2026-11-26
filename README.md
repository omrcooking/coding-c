# Coding C

Client-side ISO C11 compiler and in-game code editor for Minecraft 26.3 (Fabric).

No external compiler installation is required. The mod embeds Clang 19.1.0, `wasm-ld`, `wasi-libc`, and Wasmtime v51.0.0 inside the mod JAR and runs compiled C11 programs in a local WASI sandbox.

## Features
- **100% Client-Side**: Works in singleplayer and on any server without installing the mod on the server.
- **ISO C11 (`-std=c11`)**: Supports `_Static_assert`, `_Generic`, `_Alignas`/`_Alignof`, `_Noreturn`, `<stdatomic.h>`, anonymous structs/unions, VLAs, compound literals, and the standard C11 library.
- **In-Game Vector IDE** (`K` key or `/c ide`): C11 syntax highlighting, line numbers, error markers, selection, clipboard (`Ctrl+C`/`X`/`V`), undo/redo (`Ctrl+Z`/`Y`), `Ctrl+A`, `Ctrl+D`, `Ctrl+/`, `Alt+Up/Down`, `F5` compile & run, `F6` syntax check, `stdin` input, and output console.
- **Client Commands**: `/c ide`, `/c run <code>`, `/c check <code>`, `/c file <list|read|create|delete|run>`, `/c info`.
- **Built-in `<minecraft.h>`**: `mc_chat`, `mc_actionbar`, `mc_title`, `mc_player_pos`, `mc_player_name`, `mc_world_time`, `mc_setblock`, `mc_cmd`.

## Building from Source
Requires **Java 25**.

```bash
./gradlew build
```

The built mod JAR will be in `build/libs/coding-c-1.0.0.jar`.

## Licenses
- **Coding C**: MIT License (see [LICENSE](LICENSE))
- **Bundled Toolchain** (LLVM/Clang 19.1.0, `wasi-libc`, Wasmtime v51.0.0): Apache-2.0 with LLVM Exceptions / MIT (see [THIRD_PARTY_LICENSES.txt](THIRD_PARTY_LICENSES.txt))
