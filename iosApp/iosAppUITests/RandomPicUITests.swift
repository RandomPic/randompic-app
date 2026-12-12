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
        let explanation = app.alerts["Bring your photos"]
        XCTAssertTrue(explanation.waitForExistence(timeout: 10), "the app explains before the system asks")
        XCTAssertTrue(explanation.buttons["Pick photos myself"].exists, "the picker stays one tap away")
        explanation.buttons["Allow access"].tap()

        systemButton(labelled: "Allow Full Access").tap()

        XCTAssertTrue(waitUntilGone(app.staticTexts["0 photos"], timeout: 60), "photos drawn from the library")
    }

    func testARefusalLeadsToThePicker() {
        app.resetAuthorizationStatus(for: .photos)
        openLobby()

        app.buttons["import_photos"].tap()
        let explanation = app.alerts["Bring your photos"]
        XCTAssertTrue(explanation.waitForExistence(timeout: 10))
        explanation.buttons["Allow access"].tap()
        systemButton(labelled: "Don").tap() // "Don't Allow", with a typographic apostrophe.

        XCTAssertTrue(app.buttons["Cancel"].waitForExistence(timeout: 20), "the system picker opens instead")
        app.buttons["Cancel"].tap()
        XCTAssertTrue(app.staticTexts["0 photos"].waitForExistence(timeout: 10), "nothing imported without a choice")
    }

    func testPickingPhotosMyselfNeverAsksForTheLibrary() {
        app.resetAuthorizationStatus(for: .photos)
        openLobby()

        app.buttons["import_photos"].tap()
        let explanation = app.alerts["Bring your photos"]
        XCTAssertTrue(explanation.waitForExistence(timeout: 10))
        explanation.buttons["Pick photos myself"].tap()

        XCTAssertTrue(app.buttons["Cancel"].waitForExistence(timeout: 20), "the system picker opens")
        XCTAssertFalse(springboard.alerts.firstMatch.exists, "and the system never asked for the library")
        app.buttons["Cancel"].tap()
    }

    // MARK: - Accessibility (issue #52)

    func testTheMainScreensPassTheAccessibilityAudit() throws {
        guard #available(iOS 17.0, *) else {
            return XCTFail("the audit needs an iOS 17 simulator or newer")
        }
        app.launch()
        XCTAssertTrue(app.buttons["host_game"].waitForExistence(timeout: 60))
        try app.performAccessibilityAudit()

        enterName("Alex")
        app.buttons["simulated_game_3"].tap()
        XCTAssertTrue(app.buttons["import_photos"].waitForExistence(timeout: 30))
        try app.performAccessibilityAudit()

        app.buttons["photo_filters"].tap()
        XCTAssertTrue(app.buttons["filters_done"].waitForExistence(timeout: 10))
        try app.performAccessibilityAudit()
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
        XCTAssertTrue(app.buttons["import_photos"].waitForExistence(timeout: 30), "the lobby")
    }

    /// A button of the system's own question about the photos, which iOS draws outside the app.
    private func systemButton(labelled prefix: String) -> XCUIElement {
        let button = springboard.buttons.matching(NSPredicate(format: "label BEGINSWITH[c] %@", prefix)).firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 20), "the system asks: \(springboard.debugDescription)")
        return button
    }

    private func waitUntilGone(_ element: XCUIElement, timeout: TimeInterval) -> Bool {
        let gone = expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: element)
        return XCTWaiter().wait(for: [gone], timeout: timeout) == .completed
    }
}
