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
    private var deviceSession: DeviceSession?
    private var camera: Camera?
    private var streamTokens: [any AnyListenerToken] = []
    private var deviceMonitorTask: Task<Void, Never>?
    private var sessionTask: Task<Void, Never>?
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
        stop()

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
        print("[RayBan] Starting device session...")

        let selector = AutoDeviceSelector(wearables: Wearables.shared)

        deviceMonitorTask = Task { @MainActor [weak self] in
            for await deviceId in selector.activeDeviceStream() {
                guard let self, !Task.isCancelled else { return }
                self.hasActiveDevice = deviceId != nil
                let device = deviceId.flatMap { Wearables.shared.deviceForIdentifier($0) }
                self.glassesName = device?.nameOrId() ?? "No Device"
                print("[RayBan] Active device: \(self.glassesName) type=\(device?.deviceType().rawValue ?? "none")")
            }
        }

        // stop() is asynchronous on the glasses, and only one session may exist at a time.
        let previousSession = deviceSession
        deviceSession = nil
        sessionTask = Task { @MainActor [weak self] in
            if let previousSession {
                for await state in previousSession.stateStream() where state == .stopped { break }
            }
            guard !Task.isCancelled else { return }
            await self?.runSession(selector: selector)
        }
    }

    /// Waits for glasses, obtains camera permission, then streams until the session stops.
    private func runSession(selector: AutoDeviceSelector) async {
        let wearables = Wearables.shared
        do {
            // createSession throws noEligibleDevice until the selector has found the glasses.
            var deviceId: DeviceIdentifier?
            for await candidate in selector.activeDeviceStream() {
                if let candidate {
                    deviceId = candidate
                    break
                }
            }
            guard !Task.isCancelled, let deviceId else { return }

            if wearables.deviceForIdentifier(deviceId)?.compatibility() == .deviceUpdateRequired {
                fail("Glasses need a software update. Update them in the Meta AI app.")
                return
            }

            var permission = try await wearables.checkPermissionStatus(.camera)
            if permission != .granted {
                print("[RayBan] Requesting camera permission (will open Meta AI)...")
                permission = try await wearables.requestPermission(.camera)
            }
            guard !Task.isCancelled else { return }
            guard permission == .granted else {
                fail("Camera permission denied. Grant in Meta AI app.")
                return
            }

            let session = try wearables.createSession(deviceSelector: selector)
            deviceSession = session
            streamTokens.append(session.errorPublisher.listen { [weak self] error in
                Task { @MainActor [weak self] in
                    guard let self, self.deviceSession === session else { return }
                    // Version-range warning only; the session carries on.
                    if error == .dwaOutOfStuRange {
                        print("[RayBan] Warning: \(error.description)")
                        return
                    }
                    self.fail(self.formatError(error))
                }
            })

            // Subscribe before start() so no transition is missed.
            let states = session.stateStream()
            try session.start()
            for await state in states {
                guard !Task.isCancelled else { return }
                print("[RayBan] Session state: \(state.description)")
                switch state {
                case .started:
                    if camera == nil { try startCamera(on: session) }
                case .paused:
                    connectionStatus = .connecting
                default:
                    break
                }
            }
            guard !Task.isCancelled else { return }
            sessionEnded()
        } catch {
            guard !Task.isCancelled else { return }
            let message = (error as? DeviceSessionError).map(formatError) ?? error.localizedDescription
            fail(message)
            deviceSession?.stop()
            sessionEnded()
        }
    }

    private func startCamera(on session: DeviceSession) throws {
        // Stream at 30fps, high resolution (720x1280)
        let config = StreamConfiguration(videoCodec: .raw, resolution: .high, frameRate: 30)
        guard let camera = try session.addCamera(config: config) else {
            fail("Could not open the glasses camera. Try again.")
            return
        }
        self.camera = camera
        let stream = camera.stream

        streamTokens.append(stream.statePublisher.listen { [weak self] state in
            Task { @MainActor [weak self] in
                guard let self, self.camera === camera else { return }
                print("[RayBan] Stream state: \(state)")
                switch state {
                case .streaming:
                    self.isRunning = true
                    self.connectionStatus = .connected
                case .stopped:
                    self.isRunning = false
                    self.clearFrames()
                    if case .error = self.connectionStatus { break }
                    self.connectionStatus = .disconnected
                default:
                    self.connectionStatus = .connecting
                }
            }
        })

        streamTokens.append(stream.videoFramePublisher.listen { [weak self] videoFrame in
            guard let image = videoFrame.makeUIImage() else { return }
            Task { @MainActor [weak self] in
                guard let self, self.camera === camera else { return }
                self.handleFrame(image)
            }
        })

        streamTokens.append(stream.errorPublisher.listen { [weak self] error in
            Task { @MainActor [weak self] in
                guard let self, self.camera === camera else { return }
                self.fail(self.formatError(error))
            }
        })

        stream.start()
    }

    private func handleFrame(_ image: UIImage) {
        // Always update preview
        latestImage = image
        frameCount += 1

        // Throttle JPEG for Claude
        let now = Date()
        guard now.timeIntervalSince(lastCaptureTime) >= frameInterval else { return }
        lastCaptureTime = now
        if let jpegData = image.jpegData(compressionQuality: jpegQuality) {
            latestFrame = jpegData
        }
    }

    private func fail(_ message: String) {
        print("[RayBan] Error: \(message)")
        connectionStatus = .error(message)
    }

    /// Drop frames so a question asked after the stream ends is never answered from a stale image.
    private func clearFrames() {
        latestFrame = nil
        latestImage = nil
    }

    private func sessionEnded() {
        streamTokens.removeAll()
        camera = nil
        isRunning = false
        clearFrames()
        if case .error = connectionStatus { return }
        connectionStatus = .disconnected
    }

    func stop() {
        sessionTask?.cancel()
        sessionTask = nil
        deviceMonitorTask?.cancel()
        deviceMonitorTask = nil
        // Keep the reference: the next start() waits for this session to finish stopping.
        deviceSession?.stop()
        streamTokens.removeAll()
        camera = nil
        isRunning = false
        connectionStatus = .disconnected
        clearFrames()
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

    // MARK: - Error Formatting

    private func formatError(_ error: StreamError) -> String {
        switch error {
        case .deviceNotFound: return "Glasses not found. Power on and open hinges."
        case .deviceNotConnected: return "Glasses disconnected. Check Bluetooth."
        case .permissionDenied: return "Camera permission denied. Grant in Meta AI app Settings."
        case .hingesClosed: return "Open the glasses hinges to stream."
        case .thermalHot: return "Glasses overheating. Let them cool down."
        case .batteryLow: return "Glasses battery too low to stream."
        case .timeout: return "Connection timed out. Try again."
        default: return error.description
        }
    }

    private func formatError(_ error: DeviceSessionError) -> String {
        switch error {
        case .noEligibleDevice: return "Glasses not found. Power on and open hinges."
        case .deviceNotWorn: return "Put the glasses on, then try again."
        case .notRegistered: return "Tap 'Connect Glasses' in Settings to register with Meta AI first."
        case .datAppOnTheGlassesUpdateRequired: return "Update the glasses integration in Meta AI → App connections."
        default: return error.description
        }
    }
}
