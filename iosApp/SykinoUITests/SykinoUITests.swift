// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

import XCTest

/// Sykino on the iPhone Simulator against a throwaway Jellyfin (see .github/workflows/ios.yml), never a real server.
/// The run passes TEST_RUNNER_JB_TEST_SERVER / _USER / _PASS (and the film titles); each test takes screenshots,
/// kept in the test results and, with SHOTS_DIR, as PNG files.
final class SykinoUITests: XCTestCase {
    private var app: XCUIApplication!
    private let env = ProcessInfo.processInfo.environment
    private var server: String { env["JB_TEST_SERVER"] ?? "http://127.0.0.1:8096" }
    private var user: String { env["JB_TEST_USER"] ?? "Mia" }
    private var pass: String { env["JB_TEST_PASS"] ?? "1111" }
    /// an MP4 the iPhone plays as it is, and an MKV the server has to repackage
    private var filmMp4: String { env["JB_TEST_FILM_MP4"] ?? "Big Buck Bunny" }
    private var filmMkv: String { env["JB_TEST_FILM_MKV"] ?? "Sintel" }

    override func setUp() {
        continueAfterFailure = true
    }

    override func tearDown() {
        app?.terminate()
    }

    /// a picture of the screen the moment a check fails
    override func record(_ issue: XCTIssue) {
        if app != nil { shot("failed") }
        super.record(issue)
    }

    /// Opens Sykino; signedIn: signed in by the app itself (the test run), open: the page to go to (see TestRun).
    private func launch(signedIn: Bool = true, open: String? = nil) {
        app = XCUIApplication()
        var e: [String: String] = [:]
        if let log = env["JB_TEST_LOG"] { e["JB_TEST_LOG"] = log }
        if signedIn {
            e["JB_TEST_SERVER"] = server
            e["JB_TEST_USER"] = user
            e["JB_TEST_PASS"] = pass
            if let open { e["JB_TEST_OPEN"] = open }
        } else {
            e["JB_TEST_RESET"] = "1"
        }
        app.launchEnvironment = e
        app.launch()
        log("launched (\(open ?? (signedIn ? "home" : "fresh")))")
    }

    private func log(_ s: String) { NSLog("jb-uitest %@: %@", name, s) }

    /// Anything on screen whose words contain [text] (Compose draws its own controls; this finds them by label).
    private func thing(_ text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@ OR value CONTAINS[c] %@", text, text)).firstMatch
    }

    @discardableResult
    private func see(_ text: String, _ seconds: Double = 30, file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        let e = thing(text)
        let found = e.waitForExistence(timeout: seconds)
        log("\(found ? "saw" : "did not see") \"\(text)\"")
        XCTAssertTrue(found, "\"\(text)\" never showed", file: file, line: line)
        return e
    }

    private func tap(_ text: String, _ seconds: Double = 30, file: StaticString = #filePath, line: UInt = #line) {
        let e = see(text, seconds, file: file, line: line)
        if e.exists { e.tap() }
    }

    private func type(_ text: String) {
        app.typeText(text)
    }

    private func shot(_ label: String) {
        let s = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: s)
        a.name = "\(name)-\(label)"
        a.lifetime = .keepAlways
        add(a)
        if let dir = env["SHOTS_DIR"] {
            let clean = name.replacingOccurrences(of: "[^A-Za-z0-9]+", with: "_", options: .regularExpression)
            try? s.pngRepresentation.write(to: URL(fileURLWithPath: dir).appendingPathComponent("\(clean)-\(label).png"))
        }
        log("screenshot \(label)")
    }

    /// iOS's one-time keyboard tip ("Speed up your typing…") covers half the screen on a fresh Simulator
    private func dismissKeyboardTip() {
        let ok = app.buttons["Continue"]
        if ok.waitForExistence(timeout: 2) { ok.tap(); log("closed the keyboard tip") }
    }

    private func wait(_ seconds: Double) { Thread.sleep(forTimeInterval: seconds) }

    // ---- the tests, in the order a person meets the app

    /// A fresh install: type the server's address, pick the profile (or type the name), type the password, land on Home.
    func test1SignInByHand() {
        launch(signedIn: false)
        // a fresh install asks for the language first
        see("Language", 30)
        shot("1-language")
        tap("English")
        tap("Enter an address yourself", 60)
        let field = app.textFields.firstMatch
        if field.waitForExistence(timeout: 10) { field.tap() }
        type(server)
        shot("2-address")
        dismissKeyboardTip()
        // Go on the keyboard connects, as a person would do it
        type("\n")
        // a server that shows its profiles gets "Who's watching?"; one that hides them (Jellyfin hides its
        // first admin) gets the name and password page
        let picker = thing("Who's watching?")
        let form = thing("Password or PIN")
        var waited = 0.0
        while !picker.exists && !form.exists && waited < 60 { wait(1); waited += 1 }
        shot("3-profiles")
        if picker.exists && thing(user).exists {
            log("profile picker")
            tap(user)
            wait(2)
            let pw = app.secureTextFields.firstMatch
            if pw.waitForExistence(timeout: 10) { pw.tap() }
            dismissKeyboardTip()
        } else {
            log("name and password page")
            let name = app.textFields.firstMatch
            if name.waitForExistence(timeout: 10) { name.tap() }
            dismissKeyboardTip()
            type(user)
            type("\n")   // Go on the name goes on to the password
            wait(1)
        }
        type(pass)
        shot("4-password")
        type("\n")
        see(filmMp4, 90)
        wait(4)
        shot("5-home")
    }

    func test2Home() {
        launch()
        see(filmMp4, 90)
        wait(5)
        shot("home")
        app.swipeUp()
        wait(2)
        shot("home-lower")
    }

    func test3FilmPage() {
        launch(open: "film:\(filmMp4)")
        see("Play", 60)
        wait(4)
        shot("film")
        app.swipeUp()
        wait(2)
        shot("film-lower")
    }

    /// Plays straight from the file (the log says how: "direct").
    func test4PlayMp4() {
        launch(open: "play:\(filmMp4)")
        wait(25)
        shot("playing")
        app.tap()
        wait(1)
        shot("controls")
    }

    /// An MKV: the server repackages it, so it plays all the same.
    func test5PlayMkv() {
        launch(open: "play:\(filmMkv)")
        wait(30)
        shot("playing")
        app.tap()
        wait(1)
        shot("controls")
    }

    func test6Search() {
        launch(open: "search")
        see("Find your next favourite", 60)
        let field = app.textFields.firstMatch
        if field.waitForExistence(timeout: 15) { field.tap() }
        type(String(filmMkv.prefix(4)))
        wait(4)
        see(filmMkv, 30)
        shot("search")
    }

    /// Server admin: Requests and the rest of the owner's pages.
    func test7Admin() {
        launch(open: "admin")
        see("Server admin", 60)
        wait(3)
        shot("admin")
        if thing("Requests").waitForExistence(timeout: 5) { thing("Requests").tap(); wait(5); shot("requests") }
    }

    func test8Automation() {
        launch(open: "automation")
        see("New films by themselves", 60)
        wait(2)
        shot("automation")
    }

    /// Downloads a film to the phone and plays the phone's copy (the log follows the download).
    func test9Download() {
        launch(open: "download:\(filmMp4)")
        wait(60)
        shot("download")
    }

    func test10Settings() {
        launch(open: "settings")
        see("Search settings", 60)
        wait(2)
        shot("settings")
        app.swipeUp()
        wait(2)
        shot("settings-lower")
    }

    func test11ProfileAndAbout() {
        launch(open: "profile")
        see("Administrator", 60)
        wait(3)
        shot("profile")
        app.terminate()
        launch(open: "about")
        see("Version", 60)
        wait(2)
        shot("about")
    }
}
