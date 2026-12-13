import XCTest

/// The app as a player sees it, on the simulator (issue #86): the first launch, the photo access
/// asked for only after the app has said why, the system's own question and its answers, and an
/// accessibility audit of the main screens. Each test starts as a first launch (`--fresh-start`).
///
/// The photo library comes from `scripts/test-ios.sh`, which adds the test corpus to the simulator
/// before these tests. A partly shared library is not driven here: its picker belongs to iOS.
final class RandomPicUITests: XCTestCase {

    private var app: XCUIApplication!
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchArguments = ["--fresh-start"]
    }

    override func tearDown() {
        app.terminate()
    }

    /// Without a Mac, the CI log is all there is to read: the first failure of a test prints the
    /// simulator's screen there (in base64, like the screenshot tests) and the app's elements.
    override func record(_ issue: XCTIssue) {
        if !printedTheScreen {
            printedTheScreen = true
            printScreen()
        }
        super.record(issue)
    }

    private var printedTheScreen = false

    // MARK: - First launch (audit S9)

    func testNoGameBeforeThePlayerHasChosenAName() {
        app.launch()
        let host = app.buttons["host_game"]
        XCTAssertTrue(host.waitForExistence(timeout: 60))
        XCTAssertFalse(host.isEnabled, "no game before a name")
        XCTAssertFalse(app.buttons["join_game"].isEnabled)
        XCTAssertTrue(app.staticTexts["Choose the name the other players will see"].exists)

        enterName("Alex")

        XCTAssertTrue(host.isEnabled)
        XCTAssertTrue(app.buttons["join_game"].isEnabled)
    }

    // MARK: - Photo access (decision D1)

    func testTheAppSaysWhyBeforeTheSystemAsksThenImportsFromTheLibrary() {
        app.resetAuthorizationStatus(for: .photos)
        openLobby()
        XCTAssertTrue(app.staticTexts["0 photos"].exists, "no photo before the import")

        app.buttons["import_photos"].tap()
        let explanation = explanationAlert()
        XCTAssertTrue(explanation.buttons["Pick photos myself"].exists, "the picker stays one tap away")
        explanation.buttons["Allow access"].tap()

        systemButton(labelled: "Allow Full Access").tap()

        // 50 photos drawn, sorted by Vision and prepared: 25 to 60 s on the CI simulator, without the
        // Neural Engine of an iPhone.
        XCTAssertTrue(waitUntilGone(app.staticTexts["0 photos"], timeout: 180), "photos drawn from the library")
    }

    func testARefusalLeadsToThePicker() {
        app.resetAuthorizationStatus(for: .photos)
        openLobby()

        app.buttons["import_photos"].tap()
        let explanation = explanationAlert()
        explanation.buttons["Allow access"].tap()
        systemButton(labelled: "Don").tap() // "Don't Allow", with a typographic apostrophe.

        let close = pickerCloseButton()
        XCTAssertTrue(close.waitForExistence(timeout: 20), "the system picker opens instead")
        close.tap()
        XCTAssertTrue(app.staticTexts["0 photos"].waitForExistence(timeout: 10), "nothing imported without a choice")
    }

    func testPickingPhotosMyselfNeverAsksForTheLibrary() {
        app.resetAuthorizationStatus(for: .photos)
        openLobby()

        app.buttons["import_photos"].tap()
        let explanation = explanationAlert()
        explanation.buttons["Pick photos myself"].tap()

        let close = pickerCloseButton()
        XCTAssertTrue(close.waitForExistence(timeout: 20), "the system picker opens")
        XCTAssertFalse(springboard.alerts.firstMatch.exists, "and the system never asked for the library")
        close.tap()
    }

    // MARK: - Accessibility (issue #52)

    func testTheMainScreensPassTheAccessibilityAudit() throws {
        guard #available(iOS 17.0, *) else {
            return XCTFail("the audit needs an iOS 17 simulator or newer")
        }
        var issues: [String] = []
        app.launch()
        XCTAssertTrue(app.buttons["host_game"].waitForExistence(timeout: 60))
        try audit("start", into: &issues)

        enterName("Alex")
        app.buttons["simulated_game_3"].tap()
        XCTAssertTrue(app.staticTexts["connection_code"].waitForExistence(timeout: 30))
        try audit("connection", into: &issues)

        acceptPlayers(3)
        try audit("lobby", into: &issues)

        app.buttons["photo_filters"].tap()
        XCTAssertTrue(app.buttons["filters_done"].waitForExistence(timeout: 10))
        try audit("filters", into: &issues)

        XCTAssertTrue(issues.isEmpty, "accessibility issues:\n" + issues.joined(separator: "\n"))
    }

    /// Audits the screen on display and keeps its issues, so that one run lists those of every screen.
    /// Every issue is printed in the log. Contrast and text clipped at large text sizes are left to
    /// issue #52 (M4), as Antoine chose on 13 Dec. 2026: the palette is Android's too, so both apps
    /// change together there. Every other kind of issue fails the test.
    @available(iOS 17.0, *)
    private func audit(_ screen: String, into issues: inout [String]) throws {
        let inIssue52: XCUIAccessibilityAuditType = [.contrast, .textClipped]
        var found: [String] = []
        try app.performAccessibilityAudit { issue in
            let element = issue.element.map { "\($0.elementType.rawValue) \"\($0.label)\" \($0.identifier)" } ?? "no element"
            let line = "\(screen): \(issue.compactDescription) (\(element)): \(issue.detailedDescription)"
            let fails = !inIssue52.contains(issue.auditType)
            print("ACCESSIBILITY \(fails ? "FAIL" : "issue #52") \(line)")
            if fails { found.append(line) }
            return true // Kept here, and failed once all the screens are audited.
        }
        issues += found
    }

    // MARK: - Helpers

    private func enterName(_ name: String) {
        let field = app.textFields["name_field"].exists ? app.textFields["name_field"] : app.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        field.tap()
        field.typeText(name)
        XCTAssertTrue(app.buttons["host_game"].isEnabled)
    }

    /// The lobby of a game against two simulated players, from a first launch.
    private func openLobby() {
        app.launch()
        XCTAssertTrue(app.buttons["host_game"].waitForExistence(timeout: 60))
        enterName("Alex")
        app.buttons["simulated_game_2"].tap()
        acceptPlayers(2)
        XCTAssertTrue(app.buttons["import_photos"].waitForExistence(timeout: 30), "the lobby")
    }

    /// Accepts the simulated players one by one, as the host does once the codes match: until then,
    /// their question covers the lobby.
    private func acceptPlayers(_ count: Int) {
        let code = app.staticTexts["connection_code"]
        for _ in 0..<count {
            XCTAssertTrue(code.waitForExistence(timeout: 30), "a player asks to join")
            let shown = code.label
            app.buttons["accept_connection"].tap()
            // The next player's question takes the place of this one.
            _ = wait(until: NSPredicate(format: "exists == false OR label != %@", shown), on: code, timeout: 10)
        }
        XCTAssertTrue(app.staticTexts["Ana (sim)"].waitForExistence(timeout: 10), "the players are in the lobby")
    }

    /// The app's own explanation, before the system's question (decision D1).
    private func explanationAlert() -> XCUIElement {
        let alert = app.alerts.firstMatch
        XCTAssertTrue(alert.waitForExistence(timeout: 10), "the app explains before the system asks")
        XCTAssertTrue(alert.staticTexts["Bring your photos"].exists)
        return alert
    }

    /// The button that closes the system's photo picker without a photo.
    private func pickerCloseButton() -> XCUIElement {
        let names = ["Cancel", "Close"]
        return app.buttons.matching(NSPredicate(format: "label IN %@ OR identifier IN %@", names, names)).firstMatch
    }

    /// A button of the system's own question about the photos, which iOS draws outside the app.
    private func systemButton(labelled prefix: String) -> XCUIElement {
        let button = springboard.buttons.matching(NSPredicate(format: "label BEGINSWITH[c] %@", prefix)).firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 20), "the system asks: \(springboard.debugDescription)")
        return button
    }

    private func printScreen() {
        let test = name.split(separator: " ").last.map { String($0.dropLast()) } ?? "test"
        let encoded = XCUIScreen.main.screenshot().pngRepresentation.base64EncodedString()
        print("BEGIN-IOS-SCREENSHOT ui_\(test)")
        var start = encoded.startIndex
        while start < encoded.endIndex {
            let end = encoded.index(start, offsetBy: 4_000, limitedBy: encoded.endIndex) ?? encoded.endIndex
            print(encoded[start..<end])
            start = end
        }
        print("END-IOS-SCREENSHOT")
        print("BEGIN-APP-ELEMENTS ui_\(test)\n\(app.debugDescription)\nEND-APP-ELEMENTS")
    }

    private func waitUntilGone(_ element: XCUIElement, timeout: TimeInterval) -> Bool {
        wait(until: NSPredicate(format: "exists == false"), on: element, timeout: timeout)
    }

    private func wait(until predicate: NSPredicate, on element: XCUIElement, timeout: TimeInterval) -> Bool {
        let expectation = XCTNSPredicateExpectation(predicate: predicate, object: element)
        return XCTWaiter().wait(for: [expectation], timeout: timeout) == .completed
    }
}
