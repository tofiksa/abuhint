# Klienten husker hvilke oppfølgingssvar den har vist

Et oppfølgingssvar kan bli klart mens klienten er frakoblet, og må derfor kunne hentes senere uten å vises to ganger. Backend lagrer det siste oppfølgingssvaret med tidspunkt på oppgaven og sender det med i øyeblikksbildet av oppgavene, mens hver klient husker tidspunktet for det siste svaret den har vist. Slik slipper backend å kjenne til enhetene til brukeren, og en ny enhet starter fra det nyeste svaret uten å vise gamle.

## Vurderte alternativer

- **Leveringsstatus per enhet i backend**: krever registrering av enheter, kvittering fra klienten og opprydding etter enheter som ikke lenger er i bruk.
- **Én felles «levert»-status på oppgaven**: svaret ville bare blitt vist på den første enheten som hentet det.
