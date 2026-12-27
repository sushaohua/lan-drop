import AVFoundation
import SwiftUI

struct QrScannerSheet: View {
    let isPairing: Bool
    let feedback: String?
    let onClose: () -> Void
    let onScanned: (String) -> Void

    @State private var torchOn = false
    @State private var scanLineOffset: CGFloat = -95

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            CameraQrRepresentable(
                isBusy: isPairing,
                torchOn: $torchOn,
                onScanned: onScanned
            )
            .ignoresSafeArea()

            // Viewfinder reticle
            ZStack {
                RoundedRectangle(cornerRadius: 20)
                    .stroke(Color(red: 0.0, green: 0.4, blue: 1.0), lineWidth: 3)
                    .frame(width: 230, height: 230)

                Rectangle()
                    .fill(Color(red: 0.0, green: 0.4, blue: 1.0).opacity(0.85))
                    .frame(width: 200, height: 2.5)
                    .cornerRadius(2)
                    .offset(y: scanLineOffset)
                    .onAppear {
                        withAnimation(.easeInOut(duration: 1.8).repeatForever(autoreverses: true)) {
                            scanLineOffset = 95
                        }
                    }
            }

            VStack {
                HStack {
                    Text("扫描电脑端二维码")
                        .font(.headline)
                        .foregroundColor(.white)
                    Spacer()
                    Button {
                        torchOn.toggle()
                    } label: {
                        Image(systemName: torchOn ? "flashlight.on.fill" : "flashlight.off.fill")
                            .foregroundColor(torchOn ? .yellow : .white)
                            .padding(10)
                            .background(Color.black.opacity(0.55))
                            .clipShape(Circle())
                    }
                    Button(action: onClose) {
                        Image(systemName: "xmark")
                            .foregroundColor(.white)
                            .padding(10)
                            .background(Color.black.opacity(0.55))
                            .clipShape(Circle())
                    }
                }
                .padding()

                Spacer()

                Text(feedback ?? "将电脑端 LanDrop 二维码置于框内")
                    .font(.subheadline)
                    .foregroundColor(.white)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .background(Color.black.opacity(0.65))
                    .clipShape(Capsule())
                    .padding(.bottom, 40)
            }

            if isPairing {
                Color.black.opacity(0.55).ignoresSafeArea()
                VStack(spacing: 12) {
                    ProgressView()
                        .tint(.white)
                        .scaleEffect(1.2)
                    Text("正在配对连接电脑...")
                        .foregroundColor(.white)
                        .font(.subheadline)
                }
            }
        }
    }
}

private struct CameraQrRepresentable: UIViewControllerRepresentable {
    let isBusy: Bool
    @Binding var torchOn: Bool
    let onScanned: (String) -> Void

    func makeUIViewController(context: Context) -> QrCameraViewController {
        let vc = QrCameraViewController()
        vc.onScanned = onScanned
        return vc
    }

    func updateUIViewController(_ uiViewController: QrCameraViewController, context: Context) {
        uiViewController.isBusy = isBusy
        uiViewController.setTorch(torchOn)
    }
}

private final class QrCameraViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var onScanned: ((String) -> Void)?
    var isBusy: Bool = false

    private let session = AVCaptureSession()
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var videoDevice: AVCaptureDevice?
    private var lastTriggerTime: TimeInterval = 0

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        setupCamera()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        setTorch(false)
        if session.isRunning {
            session.stopRunning()
        }
    }

    func setTorch(_ on: Bool) {
        guard let device = videoDevice, device.hasTorch else { return }
        do {
            try device.lockForConfiguration()
            device.torchMode = on ? .on : .off
            device.unlockForConfiguration()
        } catch {
            // ignore torch errors
        }
    }

    private func setupCamera() {
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device) else {
            return
        }
        videoDevice = device
        if session.canAddInput(input) {
            session.addInput(input)
        }

        let output = AVCaptureMetadataOutput()
        if session.canAddOutput(output) {
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: DispatchQueue.main)
            output.metadataObjectTypes = [.qr]
        }

        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        view.layer.addSublayer(layer)
        previewLayer = layer

        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            self?.session.startRunning()
        }
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard !isBusy,
              let readable = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
              let value = readable.stringValue, !value.isEmpty else {
            return
        }
        let now = Date().timeIntervalSince1970
        guard now - lastTriggerTime > 2.0 else { return }
        lastTriggerTime = now
        onScanned?(value)
    }
}
