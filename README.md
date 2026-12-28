# ReFigura (English)

[![Donate on Boosty](https://img.shields.io/badge/Donate-Boosty-F15F2C?logo=boosty&logoColor=white)](https://boosty.to/glam_ardor/donate?utm_source=git&utm_medium=readme&utm_campaign=refigura)

**An unofficial fork of [Figura](https://github.com/FiguraMC/Figura), updated to Minecraft 26.3.** Not affiliated with FiguraMC.

- Avatars and scripts made for Figura 0.1.6 work as they are.
- Crowds of avatars several times faster: other players' avatars run and draw on worker threads, Lua scripts are compiled to Java bytecode, the Lua–Java bridge works without reflection.
- ExtraBone, Figura v5 and FiguraSVC built in.
- Offline-mode players get avatars too: with the FiguraShareBridge plugin on the server they wear their own avatars and see others', and licensed players running ReFigura pass them the avatars and pings from the official Figura server. Licensed accounts use the official server as usual, on any server.
- Crowd control: distance, avatar limit, skipping avatars behind you, keys to block or reload the player you look at, the heaviest avatars in F3.
- LuaJ crashes fixed (VerifyError in compiled scripts), present in the original too.

Same crowd, Vulkan, same PC, only Fabric API and the mod: NoFigura 0.1.6.13 111 / 59 FPS, ReFigura 319 / 232 FPS (normal / heavy crowd). The original Figura has no 26.x release to compare with.

ReFigura replaces Figura (same mod id `figura`): remove Figura or NoFigura, and the ExtraBone, Figura v5 and FiguraSVC add-ons.

Credits: ReFigura by Glam_Ardor; Figura by FiguraMC (see CREDITS); ExtraBone by AsamiKafune, Figura v5 add-on by PenguinEncounter, FiguraSVC by KnownSH. Licensed under PolyForm Noncommercial 1.0.0 like Figura; ExtraBone CC BY-NC-SA 4.0, FiguraSVC LGPL-2.1, v5 add-on MIT.

## Source

[Codeberg](https://codeberg.org/Glam_Ardor/refigura) · [GitHub](https://github.com/GlamArdor/refigura)

## Support

ReFigura is free and noncommercial, and it stays that way. Donations are voluntary and unlock nothing: [donate on Boosty](https://boosty.to/glam_ardor/donate?utm_source=git&utm_medium=readme&utm_campaign=refigura). To support the original Figura, use the donation links on [its page](https://github.com/FiguraMC/Figura).

---

# ReFigura

[![Поддержать на Boosty](https://img.shields.io/badge/Donate-Boosty-F15F2C?logo=boosty&logoColor=white)](https://boosty.to/glam_ardor/donate?utm_source=git&utm_medium=readme&utm_campaign=refigura)

**Неофициальный форк [Figura](https://github.com/FiguraMC/Figura), обновлённый до Minecraft 26.3.** Не связан с FiguraMC.

Оригинальная Figura остановилась на 1.21.11. ReFigura переносит её на 26.3 (Fabric, OpenGL и Vulkan) и заодно переделывает всё, что тормозило в толпе.

## Что внутри

- **Аватары и скрипты Figura 0.1.6 работают как есть.** Версия для скриптов осталась 0.1.6, переделывать ничего не нужно.
- **Толпа в разы быстрее.** Чужие аватары считаются и рисуются на нескольких потоках, Lua-скрипты компилируются в байткод Java, мост Lua–Java обходится без рефлексии.
- **Встроены ExtraBone, Figura v5 и FiguraSVC.** Отдельно их ставить не нужно.
- **Контроль толпы:** дальность, лимит аватаров, пропуск тех, кто за спиной, клавиши «заблокировать / перезагрузить игрока в прицеле», самые тяжёлые аватары в F3.
- **Пиратка тоже с аватарами.** Если на сервере стоит плагин FiguraShareBridge, игроки с пиратскими аккаунтами носят свои аватары и видят чужие, а лицензионные игроки с ReFigura сами пересылают им аватары и пинги с официального сервера Фигуры. Лицензия при этом работает с официальным сервером как обычно, на любых серверах.
- **Исправлены вылеты LuaJ** (VerifyError скомпилированных скриптов), которые есть и в оригинале.

## Цифры

Одна и та же толпа аватаров, Vulkan, один компьютер, в сборке только Fabric API и сам мод:

| | обычная толпа | тяжёлая толпа |
|---|---|---|
| NoFigura 0.1.6.13 | 111 FPS | 59 FPS |
| **ReFigura** | **319 FPS** | **232 FPS** |

Оригинальная Figura под 26.x не выходила, поэтому напрямую её не сравнить.

## Установка

ReFigura заменяет Figura: id мода тот же (`figura`), поэтому оригинальную Figura и NoFigura нужно удалить. Аддоны ExtraBone, Figura v5 и FiguraSVC тоже удалить, они уже внутри.

## Авторы

- ReFigura: Glam_Ardor
- Figura: команда FiguraMC (skyrina, lumelia, UnlikePaladin, omoflop и все из [CREDITS](https://codeberg.org/Glam_Ardor/refigura/src/branch/master/CREDITS))
- ExtraBone: AsamiKafune · Figura v5: PenguinEncounter · FiguraSVC: KnownSH

## Лицензии

Код Figura распространяется под PolyForm Noncommercial 1.0.0, ReFigura тоже: бесплатно и некоммерчески. ExtraBone распространяется под CC BY-NC-SA 4.0, FiguraSVC под LGPL-2.1, Figura v5 под MIT.

## Поддержать

ReFigura бесплатная и некоммерческая, такой и останется. Донат добровольный и ничего не открывает: [поддержать на Boosty](https://boosty.to/glam_ardor/donate?utm_source=git&utm_medium=readme&utm_campaign=refigura). Авторов оригинальной Figura можно поддержать по ссылкам на [её странице](https://github.com/FiguraMC/Figura).
