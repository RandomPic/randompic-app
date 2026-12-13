# Captures de référence des écrans iOS

`ScreenshotTests` dessine chaque écran du jeu avec `ImageRenderer` (iPhone 390 × 844 points, échelle 2)
et le compare au PNG de même nom dans ce dossier. Une capture absente ou différente fait échouer le
test et s'imprime dans le journal, en base64, entre `BEGIN-IOS-SCREENSHOT <nom>` et
`END-IOS-SCREENSHOT`, pour être décodée, relue puis ajoutée ici.
