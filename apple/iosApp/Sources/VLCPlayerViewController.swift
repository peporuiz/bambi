import UIKit
import AVFoundation
#if canImport(VLCKitSPM)
import VLCKitSPM
#else
import VLCKit
#endif

/// Reproductor de vídeo integrado en Bambi (motor VLC): abre MKV, MP4, subtítulos y varias pistas de audio.
final class VLCPlayerViewController: UIViewController, VLCMediaPlayerDelegate {
    private let url: URL
    private let titleText: String
    private let introSkip: Int?
    private let player = VLCMediaPlayer()
    private let media: VLCMedia

    private let videoView = UIView()
    private let controls = UIView()
    private let spinner = UIActivityIndicatorView(style: .large)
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
    private let skipIntroButton = UIButton(type: .system)

    private var timer: Timer?
    private var hideWork: DispatchWorkItem?
    private var scrubbing = false
    private var controlsVisible = true
    private var started = false
    private var lastTime: Int32 = -1
    private var stalledTicks = 0
    private var introHandled = false

    init(url: URL, title: String, introSkip: Int?) {
        self.url = url
        self.titleText = title
        self.introSkip = introSkip
        self.media = VLCMedia(url: url)
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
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
        timer?.invalidate()
        timer = nil
        UIApplication.shared.isIdleTimerDisabled = false
        player.stop()
    }

    // MARK: - Controles

    private func symbol(_ name: String, size: CGFloat = 26) -> UIImage? {
        UIImage(systemName: name, withConfiguration: UIImage.SymbolConfiguration(pointSize: size, weight: .semibold))
    }

    private func buildControls() {
        controls.translatesAutoresizingMaskIntoConstraints = false
        controls.backgroundColor = UIColor.black.withAlphaComponent(0.4)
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

        // Centro: -10 s, reproducir/pausa, +10 s.
        backButton.setImage(symbol("gobackward.10", size: 34), for: .normal)
        backButton.tintColor = .white
        backButton.addTarget(self, action: #selector(back10), for: .touchUpInside)
        playButton.setImage(symbol("pause.fill", size: 46), for: .normal)
        playButton.tintColor = .white
        playButton.addTarget(self, action: #selector(togglePlay), for: .touchUpInside)
        forwardButton.setImage(symbol("goforward.10", size: 34), for: .normal)
        forwardButton.tintColor = .white
        forwardButton.addTarget(self, action: #selector(forward10), for: .touchUpInside)

        let center = UIStackView(arrangedSubviews: [backButton, playButton, forwardButton])
        center.axis = .horizontal
        center.alignment = .center
        center.spacing = 56
        center.translatesAutoresizingMaskIntoConstraints = false
        controls.addSubview(center)

        // Abajo: tiempo, barra y tiempo restante.
        for label in [elapsedLabel, remainingLabel] {
            label.textColor = .white
            label.font = .monospacedDigitSystemFont(ofSize: 13, weight: .medium)
            label.text = "--:--"
        }
        elapsedLabel.textAlignment = .left
        remainingLabel.textAlignment = .right
        slider.minimumTrackTintColor = UIColor(red: 229 / 255, green: 9 / 255, blue: 20 / 255, alpha: 1)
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

        spinner.color = .white
        spinner.hidesWhenStopped = true
        spinner.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(spinner)

        // Botón flotante para saltar la introducción de las series.
        var config = UIButton.Configuration.filled()
        config.title = "Saltar introducción"
        config.image = UIImage(systemName: "forward.end.fill")
        config.imagePadding = 8
        config.cornerStyle = .capsule
        config.baseBackgroundColor = UIColor.white.withAlphaComponent(0.92)
        config.baseForegroundColor = .black
        skipIntroButton.configuration = config
        skipIntroButton.alpha = 0
        skipIntroButton.isHidden = true
        skipIntroButton.addTarget(self, action: #selector(skipIntroTapped), for: .touchUpInside)
        skipIntroButton.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(skipIntroButton)

        let guide = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            skipIntroButton.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -24),
            skipIntroButton.bottomAnchor.constraint(equalTo: guide.bottomAnchor, constant: -84),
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
        ])
    }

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

    private func refresh() {
        let icon = player.isPlaying ? "pause.fill" : "play.fill"
        playButton.setImage(symbol(icon, size: 46), for: .normal)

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

        updateIntroButton(elapsedMs: Int(now))

        let total = Int(media.length.intValue)
        guard !scrubbing, total > 0 else { return }
        slider.value = player.position
        elapsedLabel.text = format(Int(now))
        remainingLabel.text = "-" + format(total - Int(now))
    }

    /// El botón de saltar introducción se ve entre los 5 segundos y los 8 minutos, hasta que se pulsa.
    private func updateIntroButton(elapsedMs: Int) {
        guard introSkip != nil, !introHandled else { return }
        let show = elapsedMs >= 5_000 && elapsedMs <= 8 * 60_000
        if show && skipIntroButton.isHidden {
            skipIntroButton.isHidden = false
            UIView.animate(withDuration: 0.25) { self.skipIntroButton.alpha = 1 }
        } else if !show && !skipIntroButton.isHidden && elapsedMs > 8 * 60_000 {
            hideIntroButton()
        }
    }

    private func hideIntroButton() {
        introHandled = true
        UIView.animate(withDuration: 0.2, animations: { self.skipIntroButton.alpha = 0 }) { _ in
            self.skipIntroButton.isHidden = true
        }
    }

    @objc private func skipIntroTapped() {
        player.jumpForward(Int32(introSkip ?? 85))
        hideIntroButton()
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
