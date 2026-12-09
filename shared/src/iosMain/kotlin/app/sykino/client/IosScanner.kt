// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import kotlin.coroutines.resume
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVCaptureConnection
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVCaptureDeviceInput
import platform.AVFoundation.AVCaptureMetadataOutput
import platform.AVFoundation.AVCaptureMetadataOutputObjectsDelegateProtocol
import platform.AVFoundation.AVCaptureOutput
import platform.AVFoundation.AVCaptureSession
import platform.AVFoundation.AVCaptureVideoPreviewLayer
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVMetadataMachineReadableCodeObject
import platform.AVFoundation.AVMetadataObjectTypeQRCode
import platform.CoreGraphics.CGRectMake
import platform.UIKit.UIButton
import platform.UIKit.UIButtonTypeSystem
import platform.UIKit.UIColor
import platform.UIKit.UIControlEventTouchUpInside
import platform.UIKit.UIControlStateNormal
import platform.UIKit.UIFont
import platform.UIKit.UIModalPresentationFullScreen
import platform.UIKit.UIViewController
import platform.darwin.NSObject
import platform.darwin.dispatch_get_main_queue
import platform.objc.sel_registerName

/** Scan a TV: the camera, full screen, until it reads a QR code (its text) or Close is tapped (null). */
@OptIn(ExperimentalForeignApi::class)
internal object IosScanner {
    private var keep: Any? = null

    suspend fun scan(): String? = withContext(Dispatchers.Main) {
        val top = IosScreen.top() ?: return@withContext null
        val camera = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo) ?: return@withContext null
        val input = AVCaptureDeviceInput.deviceInputWithDevice(camera, null) ?: return@withContext null
        suspendCancellableCoroutine { cont ->
            val session = AVCaptureSession()
            val vc = UIViewController()
            vc.modalPresentationStyle = UIModalPresentationFullScreen
            vc.view.backgroundColor = UIColor.blackColor
            fun finish(text: String?) {
                if (!cont.isActive) return
                session.stopRunning()
                vc.dismissViewControllerAnimated(true, null)
                keep = null
                cont.resume(text)
            }
            val reader = object : NSObject(), AVCaptureMetadataOutputObjectsDelegateProtocol {
                override fun captureOutput(output: AVCaptureOutput, didOutputMetadataObjects: List<*>, fromConnection: AVCaptureConnection) {
                    val code = didOutputMetadataObjects.filterIsInstance<AVMetadataMachineReadableCodeObject>().firstNotNullOfOrNull { it.stringValue }
                    if (code != null) finish(code)
                }
            }
            val closer = object : NSObject() {
                @ObjCAction fun close() = finish(null)
            }
            keep = listOf(reader, closer)
            if (session.canAddInput(input)) session.addInput(input)
            val output = AVCaptureMetadataOutput()
            if (session.canAddOutput(output)) {
                session.addOutput(output)
                output.setMetadataObjectsDelegate(reader, dispatch_get_main_queue())
                output.metadataObjectTypes = listOf(AVMetadataObjectTypeQRCode)
            }
            val preview = AVCaptureVideoPreviewLayer(session = session)
            preview.videoGravity = AVLayerVideoGravityResizeAspectFill
            preview.frame = vc.view.bounds
            vc.view.layer.addSublayer(preview)
            val close = UIButton.buttonWithType(UIButtonTypeSystem)
            close.setTitle(app.sykino.client.ui.Words.tr("Close"), UIControlStateNormal)
            close.titleLabel?.setFont(UIFont.boldSystemFontOfSize(18.0))
            close.setTitleColor(UIColor.whiteColor, UIControlStateNormal)
            close.setFrame(CGRectMake(20.0, 50.0, 120.0, 44.0))
            close.addTarget(closer, sel_registerName("close"), UIControlEventTouchUpInside)
            vc.view.addSubview(close)
            top.presentViewController(vc, true) { preview.frame = vc.view.bounds }
            // starting the camera takes a moment, off the screen's thread
            platform.darwin.dispatch_async(platform.darwin.dispatch_get_global_queue(0, 0u)) { session.startRunning() }
            cont.invokeOnCancellation { platform.darwin.dispatch_async(dispatch_get_main_queue()) { finish(null) } }
        }
    }
}
