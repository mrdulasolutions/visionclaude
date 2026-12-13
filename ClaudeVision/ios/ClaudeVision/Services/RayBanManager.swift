import Foundation
import Combine
import UIKit
import MWDATCore
import MWDATCamera

@MainActor
class RayBanManager: NSObject, ObservableObject, FrameSource {

    // MARK: - FrameSource Protocol

    @Published var latestFrame: Data?
    @Published var latestImage: UIImage?
    @Published private(set) var isRunning: Bool = false
    @Published private(set) var connectionStatus: FrameSourceStatus = .disconnected
    @Published var frameCount: Int = 0

    let sourceType: FrameSourceType = .rayBan

    // MARK: - State

    @Published var glassesName: String = "Not Connected"
    @Published var hasActiveDevice: Bool = false
    @Published var registrationState: String = "unregistered"
    @Published var isRegistered: Bool = false

    // DAT SDK
    private var stream: MWDATCamera.Stream?
    private var deviceSession: DeviceSession?
    private var camera: Camera?
    private var sessionStateTask: Task<Void, Never>?
    private var deviceSelector: AutoDeviceSelector?
    private var stateToken: AnyListenerToken?
    private var frameToken: AnyListenerToken?
    private var errorToken: AnyListenerToken?
    private var deviceMonitorTask: Task<Void, Never>?
    private var registrationTask: Task<Void, Never>?

    private var frameInterval: TimeInterval = 1.0
    private var jpegQuality: CGFloat = 0.5
    private var lastCaptureTime: Date = .distantPast

    // MARK: - Configuration

    func configure(frameInterval: TimeInterval = 1.0, jpegQuality: CGFloat = 0.5) {
        self.frameInterval = frameInterval
        self.jpegQuality = jpegQuality
    }

    // MARK: - Registration (MUST complete before streaming)

    func startMonitoringRegistration() {
        let wearables = Wearables.shared
        registrationTask = Task { @MainActor in
            for await state in wearables.registrationStateStream() {
                switch state {
                case .registered:
                    self.registrationState = "registered"
                    self.isRegistered = true
                    print("[RayBan] Registration complete")
                case .registering:
                    self.registrationState = "registering"
                    print("[RayBan] Registration in progress...")
                case .available, .unavailable:
                    self.registrationState = "unregistered"
                    self.isRegistered = false
                    print("[RayBan] Not registered")
                @unknown default:
                    break
                }
            }
        }

        // Check current state
        let currentState = wearables.registrationState
        switch currentState {
        case .registered:
            isRegistered = true
            registrationState = "registered"
        case .registering:
            registrationState = "registering"
        case .available, .unavailable:
            registrationState = "unregistered"
        @unknown default:
            break
        }
    }

    func register() async {
        guard !isRegistered else {
            print("[RayBan] Already registered")
            return
        }

        do {
            print("[RayBan] Starting registration with Meta AI...")
            connectionStatus = .connecting
            try await Wearables.shared.startRegistration()
        } catch {
            print("[RayBan] Registration error: \(error)")
            connectionStatus = .error("Registration failed: \(error.localizedDescription)")
        }
    }

    // MARK: - FrameSource Implementation

    func start() throws {
        guard !isRunning else { return }

        // Re-check registration state directly from SDK
        let currentState = Wearables.shared.registrationState
        if currentState == .registered {
            isRegistered = true
            registrationState = "registered"
        }

        guard isRegistered else {
            print("[RayBan] Not registered (state: \(currentState)) — starting registration first")
            connectionStatus = .error("Tap 'Connect Glasses' in Settings to register with Meta AI first")
            Task { await register() }
            return
        }

        connectionStatus = .connecting
        print("[RayBan] Starting stream session...")

        let wearables = Wearables.shared
        let selector = AutoDeviceSelector(wearables: wearables)
        self.deviceSelector = selector

        // Stream at 30fps, high resolution (720x1280)
        let config = StreamConfiguration(
            videoCodec: .raw,
            resolution: .high,
            frameRate: 30
        )
        Task { @MainActor in
            // Wait up to 10 s for a linked pair of glasses (the SDK finds them a moment late)
            for _ in 0..<20 {
                if wearables.devices.contains(where: { wearables.deviceForIdentifier($0)?.linkState == .connected }) { break }
                try? await Task.sleep(nanoseconds: 500_000_000)
            }
            let diag = self.glassesDiagnostics()
            print("[RayBan] \(diag)")
            let session: DeviceSession
            do {
                session = try wearables.createSession(deviceSelector: selector)
            } catch {
                self.connectionStatus = .error("Glasses session failed: \(error). \(diag)")
                return
            }
            self.deviceSession = session

            // Monitor device availability
            deviceMonitorTask = Task { @MainActor in
                for await device in selector.activeDeviceStream() {
                    self.hasActiveDevice = device != nil
                    if device != nil {
                        self.glassesName = "Ray-Ban Meta"
                        print("[RayBan] Device active")
                    } else {
                        self.glassesName = "No Device"
                        print("[RayBan] No active device")
                    }
                }
            }

            // Request camera permission THEN start (matches VisionClaw pattern)
            Task {
                do {
                    let wearables = Wearables.shared
                    print("[RayBan] Checking camera permission...")
                    let status = try await wearables.checkPermissionStatus(.camera)
                    print("[RayBan] Camera permission status: \(status)")
                    if status == .granted {
                        print("[RayBan] Camera permission already granted — starting session")
                        await self.startCamera(session: session, config: config)
                        print("[RayBan] Camera start requested")
                        return
                    }

                    print("[RayBan] Requesting camera permission (will open Meta AI)...")
                    let result = try await wearables.requestPermission(.camera)
                    print("[RayBan] Permission result: \(result)")
                    if result == .granted {
                        print("[RayBan] Camera permission granted — starting session")
                        await self.startCamera(session: session, config: config)
                        print("[RayBan] Camera start requested")
                    } else {
                        print("[RayBan] Camera permission denied by user")
                        self.connectionStatus = .error("Camera permission denied. Grant in Meta AI app.")
                    }
                } catch {
                    print("[RayBan] Permission error: \(error)")
                    // Try starting anyway — Developer Mode may bypass permissions
                    print("[RayBan] Attempting session start despite permission error...")
                    await self.startCamera(session: session, config: config)
                    print("[RayBan] Fallback camera start requested")
                }
            }

        }
    }

    func stop() {
        stream?.stop()
        camera?.stop()
        deviceSession?.stop()
        stateToken = nil
        frameToken = nil
        errorToken = nil
        deviceMonitorTask?.cancel()
        deviceMonitorTask = nil
        stream = nil
        camera = nil
        deviceSession = nil
        deviceSelector = nil
        isRunning = false
        connectionStatus = .disconnected
        latestFrame = nil
        latestImage = nil
        glassesName = "Not Connected"
        hasActiveDevice = false
    }

    func consumeFrame() -> Data? {
        return latestFrame
    }

    func cleanup() {
        stop()
        registrationTask?.cancel()
        registrationTask = nil
    }


    // MARK: - Diagnostics

    func glassesDiagnostics() -> String {
        let w = Wearables.shared
        let ids = w.devices
        if ids.isEmpty { return "SDK sees 0 glasses (registration: \(w.registrationState))" }
        let parts = ids.map { id -> String in
            guard let d = w.deviceForIdentifier(id) else { return "?" }
            return "\(d.nameOrId()) type=\(d.deviceType()) link=\(d.linkState) compat=\(d.compatibility())"
        }
        return "SDK sees \(ids.count): " + parts.joined(separator: "; ") + " (registration: \(w.registrationState))"
    }

    // MARK: - DAT session + camera

    private func startCamera(session: DeviceSession, config: StreamConfiguration) async {
        do {
            try session.start()
        } catch {
            print("[RayBan] Device session start error: \(error)")
            connectionStatus = .error("Glasses session failed: \(error)")
            return
        }
        // Wait until the device session is started, then attach the camera
        for await state in session.stateStream() {
            print("[RayBan] Device session state: \(state)")
            if state == .started { break }
            if state == .stopped { connectionStatus = .error("Glasses session stopped"); return }
        }
        do {
            guard let cam = try session.addCamera(config: config) else {
                connectionStatus = .error("Glasses camera unavailable")
                return
            }
            self.camera = cam
            let stream = cam.stream
            self.stream = stream
            attach(stream: stream)
            stream.start()
        } catch {
            print("[RayBan] addCamera error: \(error)")
            connectionStatus = .error("Glasses camera failed: \(error)")
        }
    }

    private func attach(stream: MWDATCamera.Stream) {
        // State changes
        stateToken = stream.statePublisher.listen { [weak self] (state: StreamState) in
            Task { @MainActor [weak self] in
                guard let self else { return }
                print("[RayBan] State: \(state)")
                switch state {
                case .streaming:
                    self.isRunning = true
                    self.connectionStatus = .connected
                case .stopped:
                    self.isRunning = false
                    self.connectionStatus = .disconnected
                case .waitingForDevice:
                    self.connectionStatus = .connecting
                case .starting:
                    self.connectionStatus = .connecting
                case .stopping:
                    self.connectionStatus = .connecting
                case .paused:
                    self.connectionStatus = .connecting
                @unknown default:
                    break
                }
            }
        }

        // Video frames
        frameToken = stream.videoFramePublisher.listen { [weak self] (videoFrame: VideoFrame) in
            Task { @MainActor [weak self] in
                guard let self else { return }

                guard let uiImage = videoFrame.makeUIImage() else { return }

                // Always update preview
                self.latestImage = uiImage
                self.frameCount += 1

                // Throttle JPEG for Claude
                let now = Date()
                if now.timeIntervalSince(self.lastCaptureTime) >= self.frameInterval {
                    self.lastCaptureTime = now
                    if let jpegData = uiImage.jpegData(compressionQuality: self.jpegQuality) {
                        self.latestFrame = jpegData
                        print("[RayBan] Captured JPEG frame (\(jpegData.count) bytes)")
                    }
                }
            }
        }

        // Errors
        errorToken = stream.errorPublisher.listen { [weak self] (error: StreamError) in
            Task { @MainActor [weak self] in
                guard let self else { return }
                let msg = self.formatError(error)
                print("[RayBan] Error: \(msg)")
                self.connectionStatus = .error(msg)
            }
        }

    }

    // MARK: - Error Formatting

    private func formatError(_ error: StreamError) -> String {
        switch error {
        case .deviceNotFound: return "Glasses not found. Power on and open hinges."
        case .deviceNotConnected: return "Glasses disconnected. Check Bluetooth."
        case .permissionDenied: return "Camera permission denied. Grant in Meta AI app Settings."
        case .hingesClosed: return "Open the glasses hinges to stream."
        case .thermalHot: return "Glasses overheating. Streaming paused."
        case .batteryLow: return "Glasses battery low."
        case .peakPowerLimit: return "Glasses power limit hit. Try again."
        case .audioStreamingError: return "Glasses audio stream failed."
        case .photoCaptureFailed: return "Photo capture failed."
        case .timeout: return "Connection timed out. Try again."
        case .videoStreamingError: return "Video stream failed. Restart app."
        case .internalError: return "Internal SDK error. Restart app."
        @unknown default: return "Unknown glasses error."
        }
    }
}
