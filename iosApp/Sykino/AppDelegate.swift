// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

import UIKit
import Shared

/// The iOS host: one window showing Sykino's shared screens; links, coming and going, and turning are passed on.
@main
class AppDelegate: UIResponder, UIApplicationDelegate {
    var window: UIWindow?

    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        // before launching ends: iOS only takes the background look's handler now
        IosApp.shared.start()
        let window = UIWindow(frame: UIScreen.main.bounds)
        window.rootViewController = IosApp.shared.makeScreen()
        window.backgroundColor = .black
        window.makeKeyAndVisible()
        self.window = window
        if let url = launchOptions?[.url] as? URL { IosApp.shared.opened(url: url.absoluteString) }
        return true
    }

    func application(_ app: UIApplication, open url: URL, options: [UIApplication.OpenURLOptionsKey: Any] = [:]) -> Bool {
        IosApp.shared.opened(url: url.absoluteString)
        return true
    }

    func applicationDidBecomeActive(_ application: UIApplication) { IosApp.shared.visible(on: true) }
    func applicationDidEnterBackground(_ application: UIApplication) { IosApp.shared.visible(on: false) }

    // a film turns the screen sideways; otherwise it turns as the phone is held
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        if IosApp.shared.landscapeOnly() { return .landscape }
        return UIDevice.current.userInterfaceIdiom == .pad ? .all : .allButUpsideDown
    }
}
