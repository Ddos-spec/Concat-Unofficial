<p align="center">
  <img src="../assets/icons/cipcit_logo_512.png" alt="CipCit" width="100" />
</p>

<h1 align="center">CipCit</h1>
<h3 align="center">El reemplazo de CapCut gratuito, de código abierto y multiplataforma.</h3>
<p align="center"><strong>CipCit is based on Concat by Jareer Abdullah, AGPL-3.0</strong></p>

[🇬🇧 English](../README.md) · [🇩🇪 Deutsch](README.de.md) · **🇪🇸 Español** · [🇫🇷 Français](README.fr.md) · [🇮🇹 Italiano](README.it.md) · [🇳🇱 Nederlands](README.nl.md) · [🇵🇱 Polski](README.pl.md) · [🇧🇷 Português (Brasil)](README.pt-BR.md) · [🇷🇺 Русский](README.ru.md) · [🇺🇦 Українська](README.uk.md) · [🇹🇷 Türkçe](README.tr.md) · [🇦🇿 Azərbaycanca](README.az.md) · [🇭🇷 Hrvatski](README.hr.md) · [🇮🇩 Bahasa Indonesia](README.id.md) · [🇻🇳 Tiếng Việt](README.vi.md) · [🇹🇭 ไทย](README.th.md) · [🇯🇵 日本語](README.ja.md) · [🇰🇷 한국어](README.ko.md) · [🇨🇳 简体中文](README.zh-Hans.md) · [🇹🇼 繁體中文](README.zh-TW.md) · [🇸🇦 العربية](README.ar.md) · [🇮🇱 עברית](README.he.md) · [🇮🇷 فارسی](README.fa.md) · [🇮🇳 हिन्दी](README.hi.md) · [🇵🇰 اردو](README.ur.md) · [🇧🇩 বাংলা](README.bn.md)

> Traducido del README en inglés el 11 de octubre de 2026. La versión en inglés es la que se mantiene al día.

## Acerca de

CipCit es un editor de vídeo gratuito y de código abierto, una alternativa a CapCut para macOS, Windows, Linux y Android. Cubre aquello para lo que la gente realmente abre CapCut: subtítulos automáticos, texto a voz, eliminación de fondo, animación por fotogramas clave, efectos y títulos, corte multipista, exportación 4K. Sin trampas: sin marca de agua, sin cuenta, sin suscripción, sin subir nada.

Todo corre en local sobre un motor nativo en Rust con un compositor por GPU. Instálalo, suelta el material, corta. Los modelos de IA para subtítulos, voces y recorte se descargan una vez desde Ajustes y después funcionan sin conexión. Tu material nunca sale de tu disco.

**Bueno para:** TikTok, Reels y Shorts, vídeos de YouTube, tutoriales y grabaciones de pantalla, clips de pódcast, memes.

**También para máquinas:** una API JSON-RPC, para que los scripts y los agentes de IA también puedan cortar vídeo con él.

## Lo más destacado

- 🚫 **Sin marcas de agua. Sin cuenta. Sin muro de pago.** Nunca.
- 🔒 **100 % local.** Nada se sube. Funciona sin conexión.
- 💬 **Subtítulos automáticos.** Whisper en local. Elige un tamaño de modelo y obtén subtítulos con estilo en la línea de tiempo.
- 🗣️ **Texto a voz + clonación de voz.** Voces locales gratuitas, o cualquier voz a partir de unos segundos de grabación.
- 🧍 **Eliminación de fondo.** Personas, objetos, o pinta la máscara tú mismo.
- 🎞️ **Fotogramas clave.** Posición, escala, rotación, opacidad, volumen, parámetros de efectos. Editor de curvas integrado.
- ✨ **100 efectos, filtros y transiciones.** Renderizados por GPU, en vivo en la vista previa.
- ✂️ **Corta rápido.** Dividir, recortar, ripple, unir, congelar fotograma, velocidad. Línea de tiempo magnética si la quieres.
- 🎚️ **Multipista, multilínea de tiempo.** Varios montajes en un proyecto. Modos de fusión, recorte, volteos.
- 📝 **Títulos.** Fuentes, trazo, sombra, placa de fondo. Preajustes para empezar.
- 🎙️ **Limpieza de voz con un interruptor.** Reducir ruido, realzar la voz, nivelar el volumen. Más ardilla, robot, teléfono y compañía.
- 📤 **Exportación.** H.264, HEVC, AV1. Hasta 4K 60, color de 10 bits.
- 🦀 **Motor nativo en Rust.** Compositor por GPU, proxies, decodificación por hardware. El 4K se desplaza con fluidez.
- 🤖 **Programable.** Una API JSON-RPC con la que los scripts y los agentes de IA pueden cortar vídeo. Compilando desde el código fuente se añaden gRPC y una herramienta de línea de comandos.
- 🖥️ **macOS, Windows, Linux, Android.** 26 idiomas. La misma app, los mismos archivos de proyecto.

## Descarga

**[GitHub Releases](https://github.com/Ddos-spec/Concat-Unofficial/releases)** tiene todas las compilaciones para todas las plataformas, con instaladores, paquetes y sumas de verificación. Para cuando quieras elegir.

CipCit está en **beta**: funciona, y aún tiene aristas. [Cuéntalo](https://github.com/Ddos-spec/CipCit-Unofficial/issues) cuando encuentres una.

**Plataformas**

- ✅ **Windows** · x86_64 (las compilaciones para ARM están en pausa, ver [#326](https://github.com/jub0t/Concat/issues/326)). Un instalador y un `.msi`. Si SmartScreen detiene una compilación sin firmar: **Más información** › **Ejecutar de todas formas**
- ✅ **macOS** · Intel y Apple Silicon. Si macOS se niega a abrir una compilación sin firmar: `xattr -dr com.apple.quarantine /Applications/CipCit.app`
- ✅ **Linux** · x86_64 y ARM. `.deb`, `.rpm`, `.AppImage` y un paquete para Arch.
- ✅ **Android** · teléfonos y tabletas
- ✅ **iOS / iPadOS** · iPhone y iPad, por sideload

✅ Compatible · 🚧 En desarrollo · 🧪 Por probar

---

CipCit is based on [Concat](https://github.com/jub0t/Concat) by Jareer Abdullah, [AGPL-3.0](../LICENSE).
