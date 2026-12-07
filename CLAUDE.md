# Kodhäst db – grundregler

Delad databaskod för Kodhästs appar (Android, webb, verktyg). Översikt och användning: [README.md](README.md).

**Svarslängd:** håll chattsvar minimala. Kod, commits och PR-beskrivningar skrivs normalt.
**Plan före kod** för större ändringar (nytt beteende, ändrat kontrakt, ny del): plan i ett issue och Mats ok.

## Regler

1. **Ingen data får tappas.** En ändring i samlingskontraktet, värdekonverteringen, export eller import täcks av
   `CollectionContract` (fake och emulator) eller rundturstesterna i `tools/test/emulator/`. Okända fält och nyare
   format bevaras alltid; nyare data än appen gör appen skrivskyddad.
2. **Samma regler i alla tre delarna.** Spärren (`CallBrake`), `SchemaPolicy`, `DbPaths`, id-kontrollen och
   felkoderna finns i Kotlin och TS; ändras den ena ändras den andra i samma PR, med samma testfall.
3. **Inget appspecifikt.** Modeller, codecs, rules och samlingslistor hör till appens repo. Testmodellerna i
   `db-testing` (`ContractModels.kt`) är påhittade.
4. **Tester på alla nivåer.** Tester tas aldrig bort för att bli gröna; flaky tester är buggar.
5. **CI-budget.** En PR kostar högst ~8 Actions-minuter; instrumenttesterna bara när PR:en rör `db-firestore` eller
   kontraktet. Inga nycklar i repot – testerna kör bara mot emulatorn (`demo-db`).
6. **Integritet.** Felmeddelanden och verktygens utskrifter nämner sökvägar, fältnamn och antal – aldrig värden.

## Bygg & test

```bash
cd android && ./gradlew test cpdCheck               # Kotlin
cd android && ./gradlew spotlessApply               # kodstil, före push – inte i CI
npm run check && npm test                           # TS-typkontroll och enhetstester
npm run test:emulator                               # webben och verktygen mot Firebase-emulatorn
```

Versionen höjs i `android/gradle.properties` och `package.json` i samma PR när en release behövs (README → Release).
