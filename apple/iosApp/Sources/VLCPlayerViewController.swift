import UIKit
import AVFoundation
#if canImport(VLCKitSPM)
import VLCKitSPM
#else
import VLCKit
#endif

private let netflixRed = UIColor(red: 229 / 255, green: 9 / 255, blue: 20 / 255, alpha: 1)

/// Lo que Kotlin le cuenta al reproductor además del enlace: por dónde empezar y cuándo salen el resumen y la introducción.
struct PlaybackPlan {
    var startMs = 0
    var recap: (start: Int, end: Int)?
    var intro: (start: Int, end: Int)?
    var fallbackSkipSec = 0

    /// Lee el JSON que prepara Kotlin (`PlayOptions`). Las claves que falten son "sin dato".
    static func parse(_ json: String) -> PlaybackPlan {
        var plan = PlaybackPlan()
        guard
            let data = json.data(using: .utf8),
            let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        else { return plan }
        func number(_ key: String, _ fallback: Int) -> Int {
            (object[key] as? NSNumber)?.intValue ?? fallback
        }
        plan.startMs = max(0, number("startMs", 0))
        let recapStart = number("recapStartMs", -1)
        let recapEnd = number("recapEndMs", -1)
        if recapStart >= 0, recapEnd > recapStart { plan.recap = (recapStart, recapEnd) }
        let introStart = number("introStartMs", -1)
        let introEnd = number("introEndMs", -1)
        if introStart >= 0, introEnd > introStart { plan.intro = (introStart, introEnd) }
        plan.fallbackSkipSec = max(0, number("fallbackSkipSec", 0))
        return plan
    }
}

/// Rueda de carga roja al estilo Netflix: un arco que gira sobre un aro tenue.
final class RedSpinnerView: UIView {
    private let track = CAShapeLayer()
    private let arc = CAShapeLayer()
    private(set) var isAnimating = false

    override init(frame: CGRect) {
        super.init(frame: frame)
        isHidden = true
        isUserInteractionEnabled = false
        for shape in [track, arc] {
            shape.fillColor = nil
            shape.lineWidth = 6
            shape.lineCap = .round
            layer.addSublayer(shape)
        }
        track.strokeColor = netflixRed.withAlphaComponent(0.18).cgColor
        arc.strokeColor = netflixRed.cgColor
        arc.strokeStart = 0
        arc.strokeEnd = 0.72
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) no se usa")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let radius = min(bounds.width, bounds.height) / 2 - arc.lineWidth / 2
        let path = UIBezierPath(
            arcCenter: CGPoint(x: bounds.midX, y: bounds.midY),
            radius: radius,
            startAngle: 0,
            endAngle: 2 * .pi,
            clockwise: true
        ).cgPath
        for shape in [track, arc] {
            shape.frame = bounds
            shape.path = path
        }
    }

    func startAnimating() {
        isHidden = false
        isAnimating = true
        // Se vuelve a poner siempre: iOS quita las animaciones cuando la vista deja de verse.
        arc.removeAnimation(forKey: "spin")
        let spin = CABasicAnimation(keyPath: "transform.rotation.z")
        spin.fromValue = 0
        spin.toValue = 2 * Double.pi
        spin.duration = 0.95
        spin.repeatCount = .infinity
        spin.isRemovedOnCompletion = false
        arc.add(spin, forKey: "spin")
    }

    func stopAnimating() {
        isAnimating = false
        isHidden = true
        arc.removeAnimation(forKey: "spin")
    }
}

/// Un botón flotante de saltar (resumen o introducción) con su ventana de tiempo y su cuenta atrás para desaparecer.
private final class SkipSlot {
    let button: UIButton
    let startMs: Int
    let endMs: Int
    /// Con valor, el botón salta esos segundos en vez de ir al final del tramo (cuando no hay datos de la serie).
    let fixedJumpSec: Int?
    var dismissed = false
    var visible = false
    var visibleTicks = 0

    init(button: UIButton, startMs: Int, endMs: Int, fixedJumpSec: Int? = nil) {
        self.button = button
        self.startMs = startMs
        self.endMs = endMs
        self.fixedJumpSec = fixedJumpSec
    }
}

/// Reproductor de vídeo integrado en Bambi (motor VLC): abre MKV, MP4, subtítulos y varias pistas de audio.
final class VLCPlayerViewController: UIViewController, VLCMediaPlayerDelegate {
    private let url: URL
    private let titleText: String
    private let plan: PlaybackPlan
    private let player = VLCMediaPlayer()
    private let media: VLCMedia

    /// Kotlin se entera de por dónde va el vídeo (posición y duración en milisegundos).
    var onProgress: ((Int, Int) -> Void)?

    private let videoView = UIView()
    private let controls = UIView()
    private let spinner = RedSpinnerView()
    private let titleLabel = UILabel()
    private let closeButton = UIButton(type: .system)
    private let playButton = UIButton(type: .system)
    private let backButton = UIButton(type: .system)
    private let forwardButton = UIButton(type: .system)
    private let audioButton = UIButton(type: .system)
    private let subsButton = UIButton(type: .system)
    private let slider = UISlider()
    private let elapsedLabel = UILabel()
    private let remainingLabel = UILabel()
    private let skipStack = UIStackView()
    private var skipSlots: [SkipSlot] = []

    private var timer: Timer?
    private var hideWork: DispatchWorkItem?
    private var scrubbing = false
    private var controlsVisible = true
    private var started = false
    private var lastTime: Int32 = -1
    private var stalledTicks = 0
    private var tick = 0
    private var resumeApplied = false
    private var seekTries = 0

    /// Cuántas pasadas del reloj (0,5 s cada una) se queda un botón de saltar si no se pulsa: 10 segundos.
    private let skipVisibleTicks = 20

    init(url: URL, title: String, plan: PlaybackPlan) {
        self.url = url
        self.titleText = title
        self.plan = plan
        self.media = VLCMedia(url: url)
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
        resumeApplied = plan.startMs <= 0
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) no se usa")
    }

    override var prefersStatusBarHidden: Bool { true }
    override var prefersHomeIndicatorAutoHidden: Bool { true }
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask {
        UIDevice.current.userInterfaceIdiom == .pad ? .all : .allButUpsideDown
    }

    // MARK: - Vida de la pantalla

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black

        videoView.translatesAutoresizingMaskIntoConstraints = false
        videoView.backgroundColor = .black
        view.addSubview(videoView)
        NSLayoutConstraint.activate([
            videoView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            videoView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            videoView.topAnchor.constraint(equalTo: view.topAnchor),
            videoView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
        ])

        buildControls()
        buildSkipButtons()

        let tap = UITapGestureRecognizer(target: self, action: #selector(toggleControls))
        videoView.addGestureRecognizer(tap)

        try? AVAudioSession.sharedInstance().setCategory(.playback)
        try? AVAudioSession.sharedInstance().setActive(true)

        player.drawable = videoView
        player.delegate = self
        player.media = media
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        UIApplication.shared.isIdleTimerDisabled = true
        spinner.startAnimating()
        player.play()
        timer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            self?.refresh()
        }
        scheduleHide()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        reportProgress()
        timer?.invalidate()
        timer = nil
        UIApplication.shared.isIdleTimerDisabled = false
        player.stop()
    }

    // MARK: - Controles (estilo Netflix: iconos rojos)

    private func symbol(_ name: String, size: CGFloat = 26) -> UIImage? {
        UIImage(systemName: name, withConfiguration: UIImage.SymbolConfiguration(pointSize: size, weight: .bold))
    }

    private func styleBig(_ button: UIButton) {
        button.tintColor = netflixRed
        button.layer.shadowColor = UIColor.black.cgColor
        button.layer.shadowOpacity = 0.55
        button.layer.shadowRadius = 8
        button.layer.shadowOffset = .zero
    }

    private func redThumb() -> UIImage {
        let size = CGSize(width: 16, height: 16)
        return UIGraphicsImageRenderer(size: size).image { _ in
            netflixRed.setFill()
            UIBezierPath(ovalIn: CGRect(origin: .zero, size: size)).fill()
        }
    }

    private func buildControls() {
        controls.translatesAutoresizingMaskIntoConstraints = false
        controls.backgroundColor = UIColor.black.withAlphaComponent(0.45)
        view.addSubview(controls)
        NSLayoutConstraint.activate([
            controls.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            controls.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            controls.topAnchor.constraint(equalTo: view.topAnchor),
            controls.bottomAnchor.constraint(equalTo: view.bottomAnchor),
        ])

        // Arriba: cerrar, título, audio y subtítulos.
        closeButton.setImage(symbol("xmark"), for: .normal)
        closeButton.tintColor = .white
        closeButton.addTarget(self, action: #selector(closePlayer), for: .touchUpInside)

        titleLabel.text = titleText
        titleLabel.textColor = .white
        titleLabel.font = .systemFont(ofSize: 17, weight: .semibold)
        titleLabel.lineBreakMode = .byTruncatingTail

        audioButton.setImage(symbol("speaker.wave.2.fill"), for: .normal)
        audioButton.tintColor = .white
        audioButton.showsMenuAsPrimaryAction = true
        audioButton.menu = UIMenu(children: [
            UIDeferredMenuElement.uncached { [weak self] completion in
                completion(self?.audioActions() ?? [])
            },
        ])

        subsButton.setImage(symbol("captions.bubble.fill"), for: .normal)
        subsButton.tintColor = .white
        subsButton.showsMenuAsPrimaryAction = true
        subsButton.menu = UIMenu(children: [
            UIDeferredMenuElement.uncached { [weak self] completion in
                completion(self?.subtitleActions() ?? [])
            },
        ])

        let top = UIStackView(arrangedSubviews: [closeButton, titleLabel, UIView(), audioButton, subsButton])
        top.axis = .horizontal
        top.alignment = .center
        top.spacing = 22
        top.translatesAutoresizingMaskIntoConstraints = false
        controls.addSubview(top)

        // Centro: -10 s, reproducir/pausa, +10 s, todo en rojo y más grande.
        backButton.setImage(symbol("gobackward.10", size: 46), for: .normal)
        backButton.addTarget(self, action: #selector(back10), for: .touchUpInside)
        playButton.setImage(symbol("pause.fill", size: 66), for: .normal)
        playButton.addTarget(self, action: #selector(togglePlay), for: .touchUpInside)
        forwardButton.setImage(symbol("goforward.10", size: 46), for: .normal)
        forwardButton.addTarget(self, action: #selector(forward10), for: .touchUpInside)
        for button in [backButton, playButton, forwardButton] { styleBig(button) }

        let center = UIStackView(arrangedSubviews: [backButton, playButton, forwardButton])
        center.axis = .horizontal
        center.alignment = .center
        center.spacing = 64
        center.translatesAutoresizingMaskIntoConstraints = false
        controls.addSubview(center)

        // Abajo: tiempo, barra roja y tiempo restante.
        for label in [elapsedLabel, remainingLabel] {
            label.textColor = .white
            label.font = .monospacedDigitSystemFont(ofSize: 13, weight: .medium)
            label.text = "--:--"
        }
        elapsedLabel.textAlignment = .left
        remainingLabel.textAlignment = .right
        slider.minimumTrackTintColor = netflixRed
        slider.maximumTrackTintColor = UIColor.white.withAlphaComponent(0.3)
        slider.setThumbImage(redThumb(), for: .normal)
        slider.addTarget(self, action: #selector(scrubStarted), for: .touchDown)
        slider.addTarget(self, action: #selector(scrubChanged), for: .valueChanged)
        slider.addTarget(self, action: #selector(scrubEnded), for: [.touchUpInside, .touchUpOutside, .touchCancel])

        elapsedLabel.widthAnchor.constraint(equalToConstant: 64).isActive = true
        remainingLabel.widthAnchor.constraint(equalToConstant: 64).isActive = true
        let bottom = UIStackView(arrangedSubviews: [elapsedLabel, slider, remainingLabel])
        bottom.axis = .horizontal
        bottom.alignment = .center
        bottom.spacing = 10
        bottom.translatesAutoresizingMaskIntoConstraints = false
        controls.addSubview(bottom)

        spinner.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(spinner)

        skipStack.axis = .vertical
        skipStack.alignment = .trailing
        skipStack.spacing = 10
        skipStack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(skipStack)

        let guide = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            skipStack.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -24),
            skipStack.bottomAnchor.constraint(equalTo: guide.bottomAnchor, constant: -84),
            top.topAnchor.constraint(equalTo: guide.topAnchor, constant: 12),
            top.leadingAnchor.constraint(equalTo: guide.leadingAnchor, constant: 20),
            top.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -20),
            center.centerXAnchor.constraint(equalTo: controls.centerXAnchor),
            center.centerYAnchor.constraint(equalTo: controls.centerYAnchor),
            bottom.leadingAnchor.constraint(equalTo: guide.leadingAnchor, constant: 20),
            bottom.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -20),
            bottom.bottomAnchor.constraint(equalTo: guide.bottomAnchor, constant: -16),
            spinner.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            spinner.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            spinner.widthAnchor.constraint(equalToConstant: 72),
            spinner.heightAnchor.constraint(equalToConstant: 72),
        ])
    }

    // MARK: - Botones de saltar resumen / introducción

    private func makeSkipButton(title: String) -> UIButton {
        var config = UIButton.Configuration.filled()
        config.title = title
        config.image = UIImage(systemName: "forward.end.fill")
        config.imagePadding = 8
        config.cornerStyle = .capsule
        config.baseBackgroundColor = UIColor.black.withAlphaComponent(0.7)
        config.baseForegroundColor = .white
        config.background.strokeColor = UIColor.white.withAlphaComponent(0.9)
        config.background.strokeWidth = 1.5
        config.contentInsets = NSDirectionalEdgeInsets(top: 12, leading: 18, bottom: 12, trailing: 18)
        let button = UIButton(configuration: config)
        button.alpha = 0
        button.isHidden = true
        button.addTarget(self, action: #selector(skipTapped(_:)), for: .touchUpInside)
        return button
    }

    private func buildSkipButtons() {
        if let recap = plan.recap {
            let button = makeSkipButton(title: "Saltar resumen")
            skipSlots.append(SkipSlot(button: button, startMs: recap.start, endMs: recap.end))
        }
        if let intro = plan.intro {
            let button = makeSkipButton(title: "Saltar introducción")
            skipSlots.append(SkipSlot(button: button, startMs: intro.start, endMs: intro.end))
        } else if plan.recap == nil && plan.fallbackSkipSec > 0 {
            // Sin datos de la serie: salto fijo, solo si Jose lo activó en Ajustes.
            let button = makeSkipButton(title: "Saltar introducción")
            skipSlots.append(SkipSlot(button: button, startMs: 5_000, endMs: 3_600_000, fixedJumpSec: plan.fallbackSkipSec))
        }
        for slot in skipSlots { skipStack.addArrangedSubview(slot.button) }
    }

    /// Cada medio segundo: enseña el botón cuando empieza su tramo, y lo quita al pulsarlo, al acabar el tramo o a los 10 s.
    private func updateSkipButtons(elapsedMs: Int) {
        for slot in skipSlots where !slot.dismissed {
            let inWindow = elapsedMs >= slot.startMs && elapsedMs < slot.endMs - 1_500
            if inWindow {
                if !slot.visible {
                    slot.visible = true
                    slot.visibleTicks = 0
                    slot.button.isHidden = false
                    UIView.animate(withDuration: 0.25) { slot.button.alpha = 1 }
                }
                slot.visibleTicks += 1
                if slot.visibleTicks > skipVisibleTicks { hideSkip(slot) }
            } else if slot.visible {
                hideSkip(slot)
            }
        }
    }

    private func hideSkip(_ slot: SkipSlot) {
        slot.dismissed = true
        slot.visible = false
        UIView.animate(withDuration: 0.2, animations: { slot.button.alpha = 0 }) { _ in
            slot.button.isHidden = true
        }
    }

    @objc private func skipTapped(_ sender: UIButton) {
        guard let slot = skipSlots.first(where: { $0.button === sender }) else { return }
        let now = Int(player.time.intValue)
        let seconds: Int
        if let fixed = slot.fixedJumpSec {
            seconds = fixed
        } else {
            seconds = Int((Double(slot.endMs - now) / 1000.0).rounded(.up))
        }
        player.jumpForward(Int32(max(1, seconds)))
        hideSkip(slot)
    }

    // MARK: - Manejo de los controles

    @objc private func toggleControls() {
        setControls(visible: !controlsVisible)
    }

    private func setControls(visible: Bool) {
        controlsVisible = visible
        UIView.animate(withDuration: 0.2) { self.controls.alpha = visible ? 1 : 0 }
        controls.isUserInteractionEnabled = visible
        if visible { scheduleHide() }
    }

    private func scheduleHide() {
        hideWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, self.player.isPlaying else { return }
            self.setControls(visible: false)
        }
        hideWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 4, execute: work)
    }

    @objc private func closePlayer() {
        reportProgress()
        player.stop()
        dismiss(animated: true)
    }

    @objc private func togglePlay() {
        if player.isPlaying { player.pause() } else { player.play() }
        refresh()
        scheduleHide()
    }

    @objc private func back10() {
        player.jumpBackward(10)
        scheduleHide()
    }

    @objc private func forward10() {
        player.jumpForward(10)
        scheduleHide()
    }

    @objc private func scrubStarted() {
        scrubbing = true
        hideWork?.cancel()
    }

    @objc private func scrubChanged() {
        let total = Int(media.length.intValue)
        if total > 0 {
            elapsedLabel.text = format(Int(slider.value * Float(total)))
            remainingLabel.text = "-" + format(Int((1 - slider.value) * Float(total)))
        }
    }

    @objc private func scrubEnded() {
        player.position = slider.value
        scrubbing = false
        scheduleHide()
    }

    // MARK: - Estado

    private func format(_ millis: Int) -> String {
        let seconds = max(0, millis / 1000)
        let h = seconds / 3600
        let m = (seconds % 3600) / 60
        let s = seconds % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%02d:%02d", m, s)
    }

    /// Cuenta a Kotlin por dónde va el vídeo. No cuenta nada mientras se está saltando al punto de reanudación.
    private func reportProgress(finished: Bool = false) {
        let total = Int(media.length.intValue)
        guard total > 0, resumeApplied || finished else { return }
        let now = finished ? total : Int(player.time.intValue)
        guard now > 0 else { return }
        onProgress?(now, total)
    }

    /// Al reanudar, VLC arranca desde el principio y aquí se salta al punto donde se quedó.
    private func applyResumeIfNeeded(now: Int) {
        guard started, !resumeApplied else { return }
        if now >= plan.startMs - 5_000 {
            resumeApplied = true
            return
        }
        if player.isSeekable {
            player.jumpForward(Int32(max(1, (plan.startMs - now) / 1000)))
            resumeApplied = true
        } else {
            seekTries += 1
            if seekTries > 40 { resumeApplied = true }
        }
    }

    private func refresh() {
        let icon = player.isPlaying ? "pause.fill" : "play.fill"
        playButton.setImage(symbol(icon, size: 66), for: .normal)

        // La rueda de carga: gira hasta que el vídeo avanza, y vuelve a girar solo si se queda parado.
        let now = player.time.intValue
        if player.isPlaying && now != lastTime && now > 0 {
            started = true
            stalledTicks = 0
            spinner.stopAnimating()
        } else if started && player.isPlaying {
            stalledTicks += 1
            if stalledTicks >= 3 { spinner.startAnimating() }
        } else if started && !player.isPlaying {
            spinner.stopAnimating()
        }
        lastTime = now

        applyResumeIfNeeded(now: Int(now))
        if started && resumeApplied { updateSkipButtons(elapsedMs: Int(now)) }

        tick += 1
        if tick % 10 == 0, player.isPlaying { reportProgress() }

        let total = Int(media.length.intValue)
        guard !scrubbing, total > 0 else { return }
        slider.value = player.position
        elapsedLabel.text = format(Int(now))
        remainingLabel.text = "-" + format(total - Int(now))
    }

    private func audioActions() -> [UIAction] {
        let names = (player.audioTrackNames as? [String]) ?? []
        let indexes = (player.audioTrackIndexes as? [NSNumber]) ?? []
        if names.isEmpty { return [UIAction(title: "Sin pistas de audio todavía", attributes: .disabled, handler: { _ in })] }
        return zip(names, indexes).map { name, index in
            UIAction(title: name, state: player.currentAudioTrackIndex == index.int32Value ? .on : .off) { [weak self] _ in
                self?.player.currentAudioTrackIndex = index.int32Value
            }
        }
    }

    private func subtitleActions() -> [UIAction] {
        let names = (player.videoSubTitlesNames as? [String]) ?? []
        let indexes = (player.videoSubTitlesIndexes as? [NSNumber]) ?? []
        if names.isEmpty { return [UIAction(title: "Este vídeo no tiene subtítulos", attributes: .disabled, handler: { _ in })] }
        return zip(names, indexes).map { name, index in
            UIAction(title: name, state: player.currentVideoSubTitleIndex == index.int32Value ? .on : .off) { [weak self] _ in
                self?.player.currentVideoSubTitleIndex = index.int32Value
            }
        }
    }

    // MARK: - VLCMediaPlayerDelegate

    func mediaPlayerStateChanged(_ aNotification: Notification) {
        DispatchQueue.main.async { [weak self] in
            guard let self = self else { return }
            switch self.player.state {
            case .opening:
                self.spinner.startAnimating()
            case .buffering:
                // VLC avisa de "buffering" también mientras se reproduce: solo cuenta antes de empezar.
                if !self.started { self.spinner.startAnimating() }
            case .playing:
                if !self.started { self.spinner.startAnimating() }
            case .error:
                self.spinner.stopAnimating()
                self.showError()
            case .ended:
                self.spinner.stopAnimating()
                self.reportProgress(finished: true)
                self.setControls(visible: true)
            default:
                break
            }
            self.refresh()
        }
    }

    private func showError() {
        let alert = UIAlertController(
            title: "No se pudo reproducir",
            message: "Prueba con otra fuente de la lista o cambia el reproductor en Ajustes.",
            preferredStyle: .alert
        )
        alert.addAction(UIAlertAction(title: "Cerrar", style: .default) { [weak self] _ in self?.closePlayer() })
        present(alert, animated: true)
    }
}
