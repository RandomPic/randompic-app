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

    /// The photos drawn from the library are reviewed before anything is sent (issue #207): one is
    /// taken out and another takes its place, the review passes the accessibility audit, and once
    /// confirmed the player is no longer "choosing their photos" in the lobby.
    func testTheAppSaysWhyBeforeTheSystemAsksThenReviewsPhotosFromTheLibrary() throws {
        guard #available(iOS 17.0, *) else {
            return XCTFail("the audit needs an iOS 17 simulator or newer")
        }
        app.resetAuthorizationStatus(for: .photos)
        openLobby()
        let choosing = app.staticTexts["choosing their photos…"]
        XCTAssertTrue(choosing.exists, "no photo before the review")
        keepDocumentsAndScreens()

        app.buttons["choose_photos"].tap()
        let explanation = explanationAlert()
        XCTAssertTrue(explanation.buttons["Pick photos myself"].exists, "the picker stays one tap away")
        explanation.buttons["Allow access"].tap()

        systemButton(labelled: "Allow Full Access").tap()

        // 50 photos drawn, with no sorting by Vision (see `keepDocumentsAndScreens`).
        let confirm = app.buttons["confirm_photos"]
        XCTAssertTrue(wait(until: NSPredicate(format: "isEnabled == true"), on: confirm, timeout: 60),
                      "photos drawn from the library, to review")
        let undo = app.buttons["undo_turn_down"]
        XCTAssertFalse(undo.isEnabled, "nothing to undo yet")
        let first = app.buttons["review_photo_0"]
        XCTAssertTrue(first.exists)
        XCTAssertTrue(first.label.hasPrefix("Photo 1 of "), first.label)

        first.tap()
        XCTAssertTrue(wait(until: NSPredicate(format: "isEnabled == true"), on: undo, timeout: 60),
                      "the photo is taken out, and can be put back")
        XCTAssertTrue(wait(until: NSPredicate(format: "isEnabled == true"), on: confirm, timeout: 60))
        var issues: [String] = []
        try audit("review", into: &issues)

        confirm.tap()
        // On a failure, the elements printed in the log say how many photos were ready (issue #179).
        XCTAssertTrue(waitUntilGone(choosing, timeout: 180), "the confirmed photos are ready in the lobby")
        XCTAssertTrue(waitUntilGone(app.staticTexts["photo_preparation"], timeout: 10), "and no longer on their way")
        XCTAssertTrue(app.buttons["start_game"].exists, "back in the lobby")
        XCTAssertTrue(issues.isEmpty, "accessibility issues:\n" + issues.joined(separator: "\n"))
    }

    func testARefusalLeadsToThePicker() {
        app.resetAuthorizationStatus(for: .photos)
        openLobby()

        app.buttons["choose_photos"].tap()
        let explanation = explanationAlert()
        explanation.buttons["Allow access"].tap()
        systemButton(labelled: "Don").tap() // "Don't Allow", with a typographic apostrophe.

        let close = pickerCloseButton()
        XCTAssertTrue(close.waitForExistence(timeout: 20), "the system picker opens instead")
        close.tap()
        XCTAssertTrue(app.staticTexts["choosing their photos…"].waitForExistence(timeout: 10), "nothing chosen without a choice")
        XCTAssertFalse(app.buttons["confirm_photos"].exists, "and nothing to review")
    }

    func testPickingPhotosMyselfNeverAsksForTheLibrary() {
        app.resetAuthorizationStatus(for: .photos)
        openLobby()

        app.buttons["choose_photos"].tap()
        let explanation = explanationAlert()
        explanation.buttons["Pick photos myself"].tap()

        let close = pickerCloseButton()
        XCTAssertTrue(close.waitForExistence(timeout: 20), "the system picker opens")
        XCTAssertFalse(springboard.alerts.firstMatch.exists, "and the system never asked for the library")
        close.tap()
    }

    // MARK: - A whole game (spec §1)

    /// A game against two simulated players, played through the screens: the host starts it with
    /// the players' photos, votes on each photo, sees whose it was and moves on, up to the scores,
    /// then goes back to the lobby. The round, the result and the scores pass the accessibility
    /// audit. Here each result waits for the host's tap (`--results-wait-for-the-host`), so that
    /// the audit reads a screen that holds still; the move on its own is tested in shared/.
    func testAWholeGameFromTheLobbyToTheScores() throws {
        guard #available(iOS 17.0, *) else {
            return XCTFail("the audit needs an iOS 17 simulator or newer")
        }
        app.launchArguments.append("--results-wait-for-the-host")
        openLobby()
        let start = app.buttons["start_game"]
        XCTAssertTrue(wait(until: NSPredicate(format: "isEnabled == true"), on: start, timeout: 30),
                      "the simulated players' photos are enough to start")
        start.tap()

        var issues: [String] = []
        let vote = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "vote_")).firstMatch
        let next = app.buttons["NEXT ROUND"]
        let scores = app.staticTexts["Final Scores"]
        var rounds = 0
        var votes = 0
        repeat {
            rounds += 1
            XCTAssertTrue(vote.waitForExistence(timeout: 30), "round \(rounds): whose photo is this?")
            XCTAssertTrue(wait(until: NSPredicate(format: "isEnabled == true"), on: vote, timeout: 30),
                          "round \(rounds): the photo is on every phone")
            XCTAssertFalse(app.buttons["submit_vote"].isEnabled, "no vote before a name is chosen")
            // The timer never holds still: waiting for it would only leave less of the round to audit.
            if rounds == 1 { try audit("round", into: &issues, settling: 2) }
            // The round's 30 s timer runs on during the audit: on a slow simulator, it may have ended
            // the round already, and the result is then on screen.
            if rounds > 1 || vote.exists {
                vote.tap()
                XCTAssertTrue(vote.isSelected, "the chosen name is marked as such")
                app.buttons["submit_vote"].tap()
                votes += 1
            }

            XCTAssertTrue(next.waitForExistence(timeout: 30), "round \(rounds): everyone has voted")
            XCTAssertTrue(app.staticTexts["It was…"].exists)
            if rounds == 1 { try audit("result", into: &issues) }
            next.tap()
            XCTAssertTrue(wait(until: NSPredicate { _, _ in vote.exists || scores.exists }, on: nil, timeout: 30),
                          "after round \(rounds): the next photo or the scores")
        } while !scores.exists && rounds < 10

        XCTAssertEqual(rounds, 6, "one round per photo: three for each simulated player")
        XCTAssertGreaterThanOrEqual(votes, 5, "this player voted in every round, the audited one aside")
        XCTAssertTrue(scores.exists)
        for player in ["Alex", "Ana (sim)", "Ben (sim)"] {
            XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label ENDSWITH %@", ". \(player)")).firstMatch.exists,
                          "\(player) is ranked")
        }
        try audit("scores", into: &issues)

        app.buttons["RETURN TO LOBBY"].tap()
        XCTAssertTrue(app.buttons["start_game"].waitForExistence(timeout: 30), "back in the lobby")

        // Between two games, the host can invite everyone to add photos, once (issue #208).
        let invite = app.buttons["invite_everyone"]
        XCTAssertTrue(invite.waitForExistence(timeout: 10), "a game was played: the host can invite everyone")
        invite.tap()
        XCTAssertTrue(wait(until: NSPredicate(format: "isEnabled == false"), on: invite, timeout: 10), "invited once")
        XCTAssertTrue(issues.isEmpty, "accessibility issues:\n" + issues.joined(separator: "\n"))
    }

    /// The host ends a game during its first round (issue #234): they are asked first, and may keep
    /// playing; once they confirm, the scores come up.
    func testTheHostEndsTheGameEarly() {
        openLobby()
        let start = app.buttons["start_game"]
        XCTAssertTrue(wait(until: NSPredicate(format: "isEnabled == true"), on: start, timeout: 30))
        XCTAssertTrue(app.staticTexts["10 rounds"].exists, "the default")
        app.buttons["Fewer rounds"].tap()
        XCTAssertTrue(app.staticTexts["5 rounds"].waitForExistence(timeout: 10))
        start.tap()

        let end = app.buttons["end_game"]
        XCTAssertTrue(end.waitForExistence(timeout: 30))
        XCTAssertTrue(app.staticTexts["Round 1 of 5"].exists)
        end.tap()
        let question = app.alerts["End the game now?"]
        XCTAssertTrue(question.waitForExistence(timeout: 10))
        question.buttons["Keep playing"].tap()
        XCTAssertTrue(waitUntilGone(question, timeout: 10))
        XCTAssertFalse(app.staticTexts["Final Scores"].exists, "the game goes on")

        end.tap()
        XCTAssertTrue(question.waitForExistence(timeout: 10))
        question.buttons["End the game"].tap()
        XCTAssertTrue(app.staticTexts["Final Scores"].waitForExistence(timeout: 30))

        // Leaving asks first too (issue #235).
        app.buttons["leave"].tap()
        let leaving = app.alerts["Leave the game?"]
        XCTAssertTrue(leaving.waitForExistence(timeout: 10))
        leaving.buttons["Stay"].tap()
        XCTAssertTrue(waitUntilGone(leaving, timeout: 10))
        app.buttons["leave"].tap()
        XCTAssertTrue(leaving.waitForExistence(timeout: 10))
        leaving.buttons["Leave"].tap()
        XCTAssertTrue(app.buttons["host_game"].waitForExistence(timeout: 30))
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
        // The sorting of the library rewrites its status line until it ends.
        let sorting = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Sorting your photos'")).firstMatch
        _ = waitUntilGone(sorting, timeout: 120)
        try audit("filters", into: &issues)
        // The end of the page, scrolled into sight, audited in turn. Dragged and held before the
        // finger lifts: a swipe sets the list gliding on, and the audit read it on the move.
        let page = app.scrollViews.firstMatch
        page.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.75)).press(
            forDuration: 0.1,
            thenDragTo: page.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)),
            withVelocity: .slow,
            thenHoldForDuration: 0.5
        )
        try audit("filters_end", into: &issues)

        XCTAssertTrue(issues.isEmpty, "accessibility issues:\n" + issues.joined(separator: "\n"))
    }

    // MARK: - Open source licenses (issue #142)

    /// The licenses screen of the built app names what the app ships, shows their texts, and passes
    /// the accessibility audit.
    func testTheLicensesNameWhatTheAppShipsWithTheirTexts() throws {
        guard #available(iOS 17.0, *) else {
            return XCTFail("the audit needs an iOS 17 simulator or newer")
        }
        app.launch()
        let licenses = app.buttons["licenses"]
        XCTAssertTrue(licenses.waitForExistence(timeout: 60))
        licenses.tap()
        XCTAssertTrue(app.buttons["library_nearby"].waitForExistence(timeout: 10))
        for id in ["library_org.jetbrains.kotlin:kotlin-stdlib", "library_boringssl-swiftpm", "notice_Protocol Buffers"] {
            XCTAssertTrue(app.buttons[id].exists, "\(id) is not on the screen")
        }
        var issues: [String] = []
        try audit("licenses", into: &issues)

        app.buttons["library_boringssl-swiftpm"].tap()
        let openSSL = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'OpenSSL Project'")).firstMatch
        XCTAssertTrue(openSSL.waitForExistence(timeout: 10), "the text of BoringSSL's license")
        try audit("license_text", into: &issues)

        app.buttons["licenses_back"].tap()
        XCTAssertTrue(app.buttons["library_nearby"].waitForExistence(timeout: 10))
        app.buttons["licenses_back"].tap()
        XCTAssertTrue(app.buttons["host_game"].waitForExistence(timeout: 10))
        XCTAssertTrue(issues.isEmpty, "accessibility issues:\n" + issues.joined(separator: "\n"))
    }

    // MARK: - Bug report (issue #53)

    /// A bug report from the start screen: written, read whole, then sent, to a relay that answers
    /// as the real one does and sends nothing (`--simulated-report-relay`). Each page passes the
    /// accessibility audit.
    func testABugReportIsReadBeforeItIsSent() throws {
        guard #available(iOS 17.0, *) else {
            return XCTFail("the audit needs an iOS 17 simulator or newer")
        }
        app.launchArguments.append("--simulated-report-relay")
        app.launch()
        let report = app.buttons["report_bug"]
        XCTAssertTrue(report.waitForExistence(timeout: 60))
        var issues: [String] = []
        try audit("start_report", into: &issues)

        report.tap()
        let check = app.buttons["check_report"]
        XCTAssertTrue(check.waitForExistence(timeout: 10))
        XCTAssertFalse(check.isEnabled, "nothing to send without a description")
        let voting = app.buttons["report_voting"]
        voting.tap()
        XCTAssertTrue(wait(until: NSPredicate(format: "isSelected == true"), on: voting, timeout: 10))
        try audit("report_writing", into: &issues)

        let field = app.descendants(matching: .any)["report_description"].firstMatch
        field.tap()
        field.typeText("The photo never came")
        XCTAssertTrue(wait(until: NSPredicate(format: "isEnabled == true"), on: check, timeout: 10))
        // The keyboard can cover the button: the page scrolls it into reach.
        for _ in 0..<3 where !check.isHittable { app.scrollViews.firstMatch.swipeUp(velocity: .slow) }
        check.tap()

        let send = app.buttons["send_report"]
        XCTAssertTrue(send.waitForExistence(timeout: 10))
        for text in ["\"category\": \"VOTING\"", "The photo never came", "\"platform\": \"IOS\""] {
            let line = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
            XCTAssertTrue(line.exists, "\(text) is not in the text to read")
        }
        try audit("report_checking", into: &issues)

        send.tap()
        let done = app.buttons["report_done"]
        XCTAssertTrue(done.waitForExistence(timeout: 10))
        XCTAssertEqual(app.staticTexts["report_outcome"].label, "Thank you! Your report was sent.")
        try audit("report_sent", into: &issues)

        done.tap()
        XCTAssertTrue(app.buttons["host_game"].waitForExistence(timeout: 10), "back on the start screen")
        XCTAssertTrue(issues.isEmpty, "accessibility issues:\n" + issues.joined(separator: "\n"))
    }

    /// The app of this repository has no relay: it offers no way to report a bug (decision D4).
    func testWithoutARelayThereIsNoBugReport() {
        app.launch()
        XCTAssertTrue(app.buttons["host_game"].waitForExistence(timeout: 60))
        XCTAssertTrue(app.buttons["licenses"].exists)
        XCTAssertFalse(app.buttons["report_bug"].exists)
    }

    // MARK: - Languages (issue #52)

    /// On a phone in French, the app speaks French: its own texts, and the lobby passes the audit
    /// with them, the longest ones. The lobby is printed in the log, to be read.
    func testTheAppSpeaksFrenchOnAFrenchPhone() throws {
        guard #available(iOS 17.0, *) else {
            return XCTFail("the audit needs an iOS 17 simulator or newer")
        }
        app.launchArguments += ["-AppleLanguages", "(fr)", "-AppleLocale", "fr_FR"]
        app.launch()
        XCTAssertTrue(app.buttons["host_game"].waitForExistence(timeout: 60))
        XCTAssertEqual(app.buttons["host_game"].label, "CRÉER UNE PARTIE")
        XCTAssertEqual(app.buttons["join_game"].label, "REJOINDRE UNE PARTIE")

        enterName("Alex")
        app.buttons["simulated_game_2"].tap()
        XCTAssertTrue(app.buttons["accept_connection"].waitForExistence(timeout: 30))
        XCTAssertEqual(app.buttons["accept_connection"].label, "Accepter")
        acceptPlayers(2)

        XCTAssertTrue(app.buttons["choose_photos"].waitForExistence(timeout: 30))
        XCTAssertEqual(app.buttons["choose_photos"].label, "CHOISIR MES PHOTOS")
        XCTAssertTrue(app.staticTexts["Salon de la partie"].exists, "the lobby's title in French")
        XCTAssertTrue(app.staticTexts["choisit ses photos…"].exists, "this player's status in French")
        printScreen(named: "french_lobby")
        var issues: [String] = []
        try audit("lobby_fr", into: &issues)
        XCTAssertTrue(issues.isEmpty, "accessibility issues:\n" + issues.joined(separator: "\n"))
    }

    /// Audits the screen on display and keeps its issues, so that one run lists those of every screen.
    /// Every kind of issue fails the test, contrast and text clipped at large sizes included since
    /// issue #52. Each one is printed in the log, with the screen the audit read.
    ///
    /// The audit reads the colours on a screenshot: it waits until the screen holds still (a page
    /// sliding in, a dialog leaving), and the contrast of text out of sight, or cut by the edge of
    /// its list, which has no colours or only some to read, is left to an audit after scrolling to it.
    ///
    /// A notification of the system over the app spoils the colours too: the simulator says "Ready
    /// for Apple Intelligence" at a moment of its own, and its banner once came during the audit of
    /// the filters, which then failed a white text at the edge of the banner. The audit starts once
    /// no banner is shown, and is made again, once, when one came while it ran and it found issues.
    /// It is made again too, twice at most, when XCTest says it could not complete it in time.
    ///
    /// `settling` is how long the screen has to hold still.
    @available(iOS 17.0, *)
    private func audit(
        _ screen: String, into issues: inout [String], settling: TimeInterval = 10, again: Bool = false, timeouts: Int = 0
    ) throws {
        dismissTheSystemBanner()
        waitUntilTheScreenIsStill(timeout: settling)
        let list = app.scrollViews.firstMatch
        let viewport = list.exists ? list.frame : nil
        let before = XCUIScreen.main.screenshot().pngRepresentation
        var found: [String] = []
        var reported = false
        do {
            try app.performAccessibilityAudit { issue in
                let element = issue.element.map {
                    "\($0.elementType.rawValue) \"\($0.label)\" \($0.identifier) at \($0.frame.integral)"
                } ?? "no element"
                let line = "\(screen): \(issue.compactDescription) (\(element)): \(issue.detailedDescription)"
                reported = true
                // What else the audit knows of a node it could not match to an element.
                if issue.element == nil { print("ACCESSIBILITY DETAIL \(screen): \(String(reflecting: issue))") }
                if issue.auditType == .contrast, let shown = issue.element, shown.exists {
                    let frame = shown.frame
                    let cut = viewport.map { frame.intersects($0) && !$0.contains(frame) } ?? false
                    if !shown.isHittable || cut {
                        print("ACCESSIBILITY OFF SCREEN \(line)")
                        return true
                    }
                }
                print("ACCESSIBILITY FAIL \(line)")
                found.append(line)
                return true // Kept here, and failed once all the screens are audited.
            }
        } catch let error as NSError where error.domain == "com.apple.xcode.xctest.accessibilityAudit"
            && error.code == -56 && timeouts < 2 {
            // "Audit failed to complete in time": XCTest gave up before the end of the screen, twice in
            // one run on a slow CI Mac (PR 181), once on the still start screen; then twice in a row, the
            // second time on a still screen (PR 219). The screen is audited again from the start, after
            // a pause: a third time-out fails the test, as any other error does.
            print("ACCESSIBILITY TIMEOUT \(screen): \(error.localizedDescription); the screen is audited again")
            _ = XCTWaiter().wait(for: [XCTestExpectation(description: "the Mac catches up")], timeout: 5)
            return try audit(screen, into: &issues, settling: settling, again: again, timeouts: timeouts + 1)
        }
        if !found.isEmpty {
            // What iOS draws over the app, to find what came over the screen.
            print("BEGIN-SYSTEM-ELEMENTS \(screen)\n\(springboard.debugDescription)\nEND-SYSTEM-ELEMENTS")
            // The elements of the app, to find which text on the screenshot none of them holds.
            print("BEGIN-APP-ELEMENTS \(screen)\n\(app.debugDescription)\nEND-APP-ELEMENTS")
            if !again, systemBanner.exists {
                print("ACCESSIBILITY BANNER \(screen): a system banner came during the audit; its issues are dropped and the screen audited again")
                printScreen(named: "audit_\(screen)_banner")
                return try audit(screen, into: &issues, settling: settling, again: true, timeouts: timeouts)
            }
        }
        issues += found
        if XCUIScreen.main.screenshot().pngRepresentation != before {
            print("ACCESSIBILITY MOVED \(screen): the screen changed during the audit")
            printScreen(named: "audit_\(screen)_before", png: before)
        }
        // What the audit saw, to read its findings without a Mac.
        if reported { printScreen(named: "audit_\(screen)") }
        // The audit tries other text sizes, and the screens lay their buttons out again when it puts the
        // usual one back. Twice on a slow CI Mac, the next tap came 0.1 s after the audit and did nothing:
        // the photo filters (PR 187), then the result's "Next round" (PR 260).
        waitUntilTheScreenIsStill(timeout: settling)
    }

    // MARK: - Helpers

    private func enterName(_ name: String) {
        let field = app.textFields["name_field"].exists ? app.textFields["name_field"] : app.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        field.tap()
        field.typeText(name)
        XCTAssertTrue(app.buttons["host_game"].isEnabled)
    }

    /// Keeps the documents and the photos of screens in the photo filters, from the lobby: the draw
    /// then needs no sorting by Vision, which took from 15 s to more than 3 min for the same photos on
    /// the CI simulators (PR 215). With one of the two still left out, Vision sorts every photo drawn.
    /// The sorting has tests of its own, and the audit of the filters waits for it.
    private func keepDocumentsAndScreens() {
        app.buttons["photo_filters"].tap()
        for category in ["document", "screen"] {
            let leftOut = app.switches["category_\(category)"]
            XCTAssertTrue(leftOut.waitForExistence(timeout: 10), "the filters offer to leave out: \(category)")
            XCTAssertEqual(leftOut.value as? String, "1", "left out by default: \(category)")
            // The switch itself, at the end of its row: a tap in the row's middle lands on its label.
            leftOut.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
            XCTAssertTrue(wait(until: NSPredicate(format: "value == '0'"), on: leftOut, timeout: 5), "kept: \(category)")
        }
        app.buttons["filters_done"].tap()
        XCTAssertTrue(app.buttons["choose_photos"].waitForExistence(timeout: 10), "back in the lobby")
    }

    /// The lobby of a game against two simulated players, from a first launch.
    private func openLobby() {
        app.launch()
        XCTAssertTrue(app.buttons["host_game"].waitForExistence(timeout: 60))
        enterName("Alex")
        app.buttons["simulated_game_2"].tap()
        acceptPlayers(2)
        XCTAssertTrue(app.buttons["choose_photos"].waitForExistence(timeout: 30), "the lobby")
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
        printScreen(named: "ui_\(test)")
        print("BEGIN-APP-ELEMENTS ui_\(test)\n\(app.debugDescription)\nEND-APP-ELEMENTS")
    }

    private func printScreen(named label: String, png: Data? = nil) {
        let encoded = (png ?? XCUIScreen.main.screenshot().pngRepresentation).base64EncodedString()
        print("BEGIN-IOS-SCREENSHOT \(label)")
        var start = encoded.startIndex
        while start < encoded.endIndex {
            let end = encoded.index(start, offsetBy: 4_000, limitedBy: encoded.endIndex) ?? encoded.endIndex
            print(encoded[start..<end])
            start = end
        }
        print("END-IOS-SCREENSHOT")
    }

    /// Until three screenshots half a second apart are the same, or `timeout`: a list that a swipe
    /// set scrolling can look still for half a second as it slows down.
    private func waitUntilTheScreenIsStill(timeout: TimeInterval = 10) {
        var last = XCUIScreen.main.screenshot().pngRepresentation
        var same = 0
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            _ = XCTWaiter().wait(for: [XCTestExpectation(description: "a moment")], timeout: 0.5)
            let now = XCUIScreen.main.screenshot().pngRepresentation
            same = now == last ? same + 1 : 0
            if same == 2 { return }
            last = now
        }
        print("The screen was still moving after \(Int(timeout)) s.")
    }

    /// A notification that iOS shows over the app, as a banner at the top of the screen.
    private var systemBanner: XCUIElement {
        springboard.descendants(matching: .any).matching(identifier: "NotificationShortLookView").firstMatch
    }

    /// Swipes the system's banner away, if one is shown, or waits until it goes by itself.
    private func dismissTheSystemBanner() {
        let banner = systemBanner
        guard banner.exists else { return }
        print("SYSTEM BANNER \"\(banner.label)\": swiped away")
        if banner.isHittable { banner.swipeUp() }
        if !waitUntilGone(banner, timeout: 15) { print("The system banner was still there after 15 s.") }
    }

    private func waitUntilGone(_ element: XCUIElement, timeout: TimeInterval) -> Bool {
        wait(until: NSPredicate(format: "exists == false"), on: element, timeout: timeout)
    }

    private func wait(until predicate: NSPredicate, on element: XCUIElement?, timeout: TimeInterval) -> Bool {
        let expectation = XCTNSPredicateExpectation(predicate: predicate, object: element)
        return XCTWaiter().wait(for: [expectation], timeout: timeout) == .completed
    }
}
