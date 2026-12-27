# État de Centre

Journal technique. Aucune valeur lue des applications, aucune donnée réelle.

## Version en essai : 0.7.0 (branche `etape-7-estimation`, non fusionnée)

- Arrêts « excessive cpu » (limite 2 % du temps éveillé) : cinq le 26 décembre sous 0.5.0. Correctif en 0.6.2
  (rien n'est lu ni dessiné écran éteint). Au 27 décembre à 19h43, aucun nouvel arrêt sur 17 heures, téléphone surtout
  éveillé : non prouvé en nuit de veille. La 0.7.0 ajoute deux réductions et relance cette observation.
- Signaux : une lecture par tranche de 30 secondes, le dernier signal servi par l'alarme.
- Widget : mesures gardées en mémoire tant que lignes et écran ne changent pas.
- Alarme de 5 minutes inchangée : l'allonger ferait dépasser le critère « jamais plus de 6 minutes ».
- Étal : champ facultatif `benefice.estime`. Tant qu'Étal ne le publie pas, Centre ne peut pas savoir si une charge manque.

## À constater sur le Pixel

Aucun arrêt sur deux nuits, redémarrage, gestes sur chaque ligne, barres MesHeures en garde, thème clair.

## Question ouverte

Le statut MoneyPilot n'est pas sur le widget quand Étal publie son bénéfice : la carte le montre. Choix de maquette à faire.
