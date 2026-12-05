# PNote

Poznámky z rodiny P-aplikací. Offline – bez internetu, bez sběru dat.

- seznam nebo dlaždice (nadpis + 2 řádky), hledání, připnuté nahoře
- obsah poznámek v telefonu šifrovaný (AES-256-GCM, klíč v úložišti klíčů Androidu)
- zámek PINem, volitelně otiskem / obličejem; se zámkem skrytí v přehledu aplikací a ve widgetu
- kontrolní seznamy (podržením +)
- widget na plochu a dlaždice „Nová poznámka“ v rychlém nastavení
- tmavý / světlý motiv, vlastní obrázek jako podklad; akcenty RAL 5026 (modrá) a RAL 3032 (rubínová)
- editor s automatickým ukládáním
- koš s obnovením (volitelně mazání po 30 dnech)
- sdílení textu do PNote z jiných aplikací a z PNote ven
- záloha / obnova do souboru JSON, volitelně zašifrovaná heslem

Balíček `cz.pnote`, minSdk 26, targetSdk 36. Gradle 9.6.1, AGP 9.3.1, Kotlin 2.3.21.
APK z GitHub Actions je v Releases.
