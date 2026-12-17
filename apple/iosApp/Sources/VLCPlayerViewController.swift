import UIKit
import AVFoundation
#if canImport(VLCKitSPM)
import VLCKitSPM
#else
import VLCKit
#endif

private let netflixRed = UIColor(red: 229 / 255, green: 9 / 255, blue: 20 / 255, alpha: 1)

/// Lo que Kotlin le cuenta al reproductor además del enlace: por dónde empezar, cuándo salen el resumen y la
/// introducción, y qué idioma de audio prefiere el usuario.
struct PlaybackPlan {
    var startMs = 0
    var recap: (start: Int, end: Int)?
    var intro: (start: Int, end: Int)?
    var fallbackSkipSec = 0
    /// Cuándo empiezan los títulos de crédito (-1 = no se sabe) y cómo se llama el episodio siguiente ("" = no hay).
    var creditsStart = -1
    var nextLabel = ""
    var subtitle = ""
    var audioLang = "es"
    var subsFallback = true
    var redButtons = true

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
        plan.creditsStart = number("creditsStartMs", -1)
        plan.nextLabel = (object["nextLabel"] as? String) ?? ""
        plan.subtitle = (object["subtitle"] as? String) ?? ""
        plan.audioLang = (object["audioLang"] as? String) ?? "es"
        plan.subsFallback = (object["subsFallback"] as? NSNumber)?.boolValue ?? true
        plan.redButtons = (object["redButtons"] as? NSNumber)?.boolValue ?? true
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

/// Degradado negro que se funde con la imagen (arriba y abajo), como las barras de Netflix.
private final class GradientView: UIView {
    override class var layerClass: AnyClass { CAGradientLayer.self }

    init(fromTop: Bool) {
        super.init(frame: .zero)
        isUserInteractionEnabled = false
        let gradient = layer as! CAGradientLayer
        gradient.colors = [UIColor.black.withAlphaComponent(0.85).cgColor, UIColor.clear.cgColor]
        gradient.startPoint = CGPoint(x: 0.5, y: fromTop ? 0 : 1)
        gradient.endPoint = CGPoint(x: 0.5, y: fromTop ? 1 : 0)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) no se usa")
    }
}

/// Un botón flotante de saltar (resumen o introducción) con su ventana de tiempo y su cuenta atrás para desaparecer.
private final class SkipSlot {
    let button: UIButton
    var startMs = -1
    var endMs = -1
    /// Con valor, el botón salta esos segundos en vez de ir al final del tramo (cuando no hay datos de la serie).
    var fixedJumpSec: Int?
    var dismissed = false
    var visible = false
    var visibleTicks = 0

    init(button: UIButton) {
        self.button = button
    }

    var hasData: Bool { startMs >= 0 && endMs > startMs }
}

/// Reproductor de vídeo integrado en Bambi (motor VLC): abre MKV, MP4, subtítulos y varias pistas de audio.
/// Los controles son propios (no los de VLC), con el aspecto de Netflix.
/// Una fila del panel de pistas: marca roja si es la elegida, idioma en negrita y, debajo, el nombre que da el vídeo.
private final class TrackRow: UIControl {
    private let box = UIStackView()

    init(title: String, detail: String?, selected: Bool, accent: UIColor) {
        super.init(frame: .zero)
        let check = UIImageView(image: UIImage(
            systemName: "checkmark",
            withConfiguration: UIImage.SymbolConfiguration(pointSize: 20, weight: .heavy)
        ))
        check.tintColor = accent
        check.contentMode = .center
        check.isHidden = !selected
        check.translatesAutoresizingMaskIntoConstraints = false
        check.widthAnchor.constraint(equalToConstant: 30).isActive = true

        let name = UILabel()
        name.text = title
        name.textColor = selected ? .white : UIColor.white.withAlphaComponent(0.92)
        name.font = .systemFont(ofSize: 20, weight: selected ? .heavy : .semibold)
        name.numberOfLines = 0

        let texts = UIStackView(arrangedSubviews: [name])
        texts.axis = .vertical
        texts.spacing = 2
        if let detail = detail, !detail.isEmpty {
            let small = UILabel()
            small.text = detail
            small.textColor = UIColor.white.withAlphaComponent(0.55)
            small.font = .systemFont(ofSize: 14, weight: .regular)
            small.numberOfLines = 0
            texts.addArrangedSubview(small)
        }

        box.axis = .horizontal
        box.alignment = .center
        box.spacing = 10
        box.isUserInteractionEnabled = false
        box.translatesAutoresizingMaskIntoConstraints = false
        box.addArrangedSubview(check)
        box.addArrangedSubview(texts)
        addSubview(box)
        NSLayoutConstraint.activate([
            box.leadingAnchor.constraint(equalTo: leadingAnchor, constant: 4),
            box.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -4),
            box.topAnchor.constraint(equalTo: topAnchor, constant: 9),
            box.bottomAnchor.constraint(equalTo: bottomAnchor, constant: -9),
        ])
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) no se usa")
    }

    override var isHighlighted: Bool {
        didSet { alpha = isHighlighted ? 0.55 : 1 }
    }
}

final class VLCPlayerViewController: UIViewController, VLCMediaPlayerDelegate, UIGestureRecognizerDelegate {
    private let url: URL
    private var titleText: String
    private var plan: PlaybackPlan
    private let player = VLCMediaPlayer()
    private var media: VLCMedia

    /// Kotlin se entera de por dónde va el vídeo (posición y duración en milisegundos).
    var onProgress: ((Int, Int) -> Void)?
    /// Kotlin se entera de cuánto dura el vídeo para afinar los tiempos de saltar.
    var onDuration: ((Int) -> Void)?
    /// Kotlin busca el siguiente episodio y lo manda con `switchTo`.
    var onNext: (() -> Void)?
    /// Sin audio ni subtítulos en español dentro del vídeo: Kotlin busca unos en internet y los manda con `attachSubtitle`.
    var onNeedSubtitles: (() -> Void)?

    private let videoView = UIView()
    private let controls = UIView()
    private let spinner = RedSpinnerView()
    private let titleLabel = UILabel()
    private let subtitleLabel = UILabel()
    private let closeButton = UIButton(type: .system)
    private let playButton = UIButton(type: .system)
    private let backButton = UIButton(type: .system)
    private let forwardButton = UIButton(type: .system)
    private let centerStack = UIStackView()
    private var speedButton = UIButton(type: .system)
    private var tracksButton = UIButton(type: .system)
    private var nextActionButton = UIButton(type: .system)
    private let actionsStack = UIStackView()
    private var actionGaps: [UIView] = []
    private var lastCompact: Bool?
    private var skipBottom: NSLayoutConstraint?
    private let slider = UISlider()
    private let elapsedLabel = UILabel()
    private let remainingLabel = UILabel()
    private let skipStack = UIStackView()
    private var nextButton = UIButton(type: .system)
    private var nextVisible = false
    private var nextBusy = false
    private let toastContainer = UIView()
    private let toastLabel = UILabel()
    private var toastWork: DispatchWorkItem?

    private var recapSlot: SkipSlot!
    private var introSlot: SkipSlot!
    private var fixedSlot: SkipSlot!

    private var timer: Timer?
    private var hideWork: DispatchWorkItem?
    private var pendingToggle: DispatchWorkItem?
    private var shownIcon = "pause.fill"
    private var lastDoubleTap = Date.distantPast
    private var scrubbing = false
    private var controlsVisible = true
    private var started = false
    private var lastTime: Int32 = -1
    private var stalledTicks = 0
    private var tick = 0
    private var resumeApplied = false
    private var seekTries = 0
    private var durationReported = false
    private var tracksChosen = false
    private var tracksTries = 0
    private var speedLabel = "1×"
    private var tracksPanel: UIView?
    private var panelTap: UITapGestureRecognizer?
    private var panelStack: UIStackView?

    /// Cuántas pasadas del reloj (0,5 s cada una) se queda un botón de saltar si no se pulsa: 25 segundos.
    private let skipVisibleTicks = 50

    /// Color de los iconos grandes: rojo o blanco, según Ajustes.
    private var accent: UIColor { plan.redButtons ? netflixRed : .white }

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
        // VLC mete dentro su propia vista con sus propios gestos y se quedaba con los toques:
        // por eso a veces un toque no mostraba los botones. Así el vídeo no recibe ninguno.
        videoView.isUserInteractionEnabled = false
        view.addSubview(videoView)
        NSLayoutConstraint.activate([
            videoView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            videoView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            videoView.topAnchor.constraint(equalTo: view.topAnchor),
            videoView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
        ])

        buildControls()
        buildSkipButtons()
        buildToast()
        applyPlan(plan)

        // Un toque muestra los controles al instante (u los oculta, esperando un momento por si es doble toque);
        // doble toque a un lado salta 10 s hacia ese lado.
        let single = UITapGestureRecognizer(target: self, action: #selector(singleTapped))
        let double = UITapGestureRecognizer(target: self, action: #selector(doubleTapped(_:)))
        double.numberOfTapsRequired = 2
        single.delegate = self
        double.delegate = self
        view.addGestureRecognizer(single)
        view.addGestureRecognizer(double)

        try? AVAudioSession.sharedInstance().setCategory(.playback)
        try? AVAudioSession.sharedInstance().setActive(true)

        player.drawable = videoView
        player.delegate = self
        player.media = media
    }

    /// Los toques sobre botones y la barra son de ellos, no de los gestos de la pantalla.
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        // Con el panel de pistas abierto, solo cuenta el toque en una zona sin texto (cierra el panel).
        if tracksPanel != nil && gestureRecognizer !== panelTap { return false }
        var current: UIView? = touch.view
        while let item = current {
            if item is UIControl { return false }
            current = item.superview
        }
        return true
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer,
                           shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool {
        true
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        UIApplication.shared.isIdleTimerDisabled = true
        setLoading(true)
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

    // MARK: - Controles (estilo Netflix)

    private func symbol(_ name: String, size: CGFloat, weight: UIImage.SymbolWeight = .bold) -> UIImage? {
        UIImage(systemName: name, withConfiguration: UIImage.SymbolConfiguration(pointSize: size, weight: weight))
    }

    /// Al pulsar, el botón se encoge un poco y vuelve con un rebote suave: se nota que "ha entrado" el toque.
    private func addPressFeedback(_ button: UIButton) {
        button.addTarget(self, action: #selector(pressDown(_:)), for: [.touchDown, .touchDragEnter])
        button.addTarget(self, action: #selector(pressUp(_:)),
                         for: [.touchUpInside, .touchUpOutside, .touchCancel, .touchDragExit])
    }

    @objc private func pressDown(_ sender: UIButton) {
        UIView.animate(withDuration: 0.12, delay: 0, options: [.beginFromCurrentState, .allowUserInteraction]) {
            sender.transform = CGAffineTransform(scaleX: 0.86, y: 0.86)
            sender.alpha = 0.8
        }
    }

    @objc private func pressUp(_ sender: UIButton) {
        UIView.animate(withDuration: 0.35, delay: 0, usingSpringWithDamping: 0.55, initialSpringVelocity: 6,
                       options: [.beginFromCurrentState, .allowUserInteraction]) {
            sender.transform = .identity
            sender.alpha = 1
        }
    }

    private func styleBig(_ button: UIButton, side: CGFloat) {
        button.translatesAutoresizingMaskIntoConstraints = false
        button.widthAnchor.constraint(equalToConstant: side).isActive = true
        button.heightAnchor.constraint(equalToConstant: side).isActive = true
        addPressFeedback(button)
        button.tintColor = accent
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

    /// Botón de texto con icono, como la fila inferior de Netflix ("Velocidad", "Audio y subtítulos").
    private func actionButton(title: String, icon: String) -> UIButton {
        var config = UIButton.Configuration.plain()
        config.title = title
        config.image = symbol(icon, size: 19, weight: .semibold)
        config.imagePadding = 8
        config.baseForegroundColor = .white
        config.contentInsets = NSDirectionalEdgeInsets(top: 8, leading: 10, bottom: 8, trailing: 10)
        config.titleTextAttributesTransformer = UIConfigurationTextAttributesTransformer { attributes in
            var updated = attributes
            updated.font = UIFont.systemFont(ofSize: 15, weight: .bold)
            return updated
        }
        let button = UIButton(configuration: config)
        button.showsMenuAsPrimaryAction = true
        return button
    }

    private func buildControls() {
        controls.translatesAutoresizingMaskIntoConstraints = false
        controls.backgroundColor = .clear
        view.addSubview(controls)
        NSLayoutConstraint.activate([
            controls.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            controls.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            controls.topAnchor.constraint(equalTo: view.topAnchor),
            controls.bottomAnchor.constraint(equalTo: view.bottomAnchor),
        ])

        // Degradados arriba y abajo en lugar de oscurecer todo el vídeo.
        let topShade = GradientView(fromTop: true)
        let bottomShade = GradientView(fromTop: false)
        for shade in [topShade, bottomShade] {
            shade.translatesAutoresizingMaskIntoConstraints = false
            controls.addSubview(shade)
        }

        // Arriba: flecha para volver, título en negrita y, debajo, temporada y episodio.
        closeButton.setImage(symbol("arrow.left", size: 24), for: .normal)
        closeButton.tintColor = .white
        closeButton.translatesAutoresizingMaskIntoConstraints = false
        closeButton.widthAnchor.constraint(equalToConstant: 48).isActive = true
        closeButton.heightAnchor.constraint(equalToConstant: 48).isActive = true
        addPressFeedback(closeButton)
        closeButton.addTarget(self, action: #selector(closePlayer), for: .touchUpInside)

        titleLabel.text = titleText
        titleLabel.textColor = .white
        titleLabel.font = .systemFont(ofSize: 19, weight: .heavy)
        titleLabel.lineBreakMode = .byTruncatingTail
        subtitleLabel.text = plan.subtitle
        subtitleLabel.textColor = UIColor.white.withAlphaComponent(0.7)
        subtitleLabel.font = .systemFont(ofSize: 14, weight: .semibold)
        subtitleLabel.lineBreakMode = .byTruncatingTail
        subtitleLabel.isHidden = plan.subtitle.isEmpty

        let titles = UIStackView(arrangedSubviews: [titleLabel, subtitleLabel])
        titles.axis = .vertical
        titles.spacing = 2

        let top = UIStackView(arrangedSubviews: [closeButton, titles, UIView()])
        top.axis = .horizontal
        top.alignment = .center
        top.spacing = 18
        top.translatesAutoresizingMaskIntoConstraints = false
        controls.addSubview(top)

        // Centro: -10 s, reproducir/pausa, +10 s (se esconden mientras carga, para no pisar la rueda).
        backButton.setImage(symbol("gobackward.10", size: 34), for: .normal)
        backButton.addTarget(self, action: #selector(back10), for: .touchUpInside)
        playButton.setImage(symbol("pause.fill", size: 48), for: .normal)
        playButton.addTarget(self, action: #selector(togglePlay), for: .touchUpInside)
        forwardButton.setImage(symbol("goforward.10", size: 34), for: .normal)
        forwardButton.addTarget(self, action: #selector(forward10), for: .touchUpInside)
        styleBig(backButton, side: 64)
        styleBig(playButton, side: 78)
        styleBig(forwardButton, side: 64)

        centerStack.addArrangedSubview(backButton)
        centerStack.addArrangedSubview(playButton)
        centerStack.addArrangedSubview(forwardButton)
        centerStack.axis = .horizontal
        centerStack.alignment = .center
        // Como en Netflix: los tres iconos bien separados (más aún en iPad).
        centerStack.spacing = UIDevice.current.userInterfaceIdiom == .pad ? 110 : 76
        centerStack.translatesAutoresizingMaskIntoConstraints = false
        controls.addSubview(centerStack)

        // Abajo: barra roja con el tiempo, y debajo la fila de botones con texto.
        for label in [elapsedLabel, remainingLabel] {
            label.textColor = .white
            label.font = .monospacedDigitSystemFont(ofSize: 13, weight: .semibold)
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

        elapsedLabel.widthAnchor.constraint(equalToConstant: 60).isActive = true
        remainingLabel.widthAnchor.constraint(equalToConstant: 60).isActive = true
        let progress = UIStackView(arrangedSubviews: [elapsedLabel, slider, remainingLabel])
        progress.axis = .horizontal
        progress.alignment = .center
        progress.spacing = 10

        speedButton = actionButton(title: "Velocidad (1×)", icon: "speedometer")
        speedButton.menu = UIMenu(children: [
            UIDeferredMenuElement.uncached { [weak self] completion in
                completion(self?.speedActions() ?? [])
            },
        ])
        tracksButton = actionButton(title: "Audio y subtítulos", icon: "captions.bubble")
        // Abre un panel superpuesto con las pistas (como Netflix), no un menú desplegable.
        tracksButton.showsMenuAsPrimaryAction = false
        tracksButton.addTarget(self, action: #selector(showTracksPanel), for: .touchUpInside)
        // Siguiente episodio, al lado de Audio y subtítulos (solo en series con un episodio después).
        nextActionButton = actionButton(title: "Siguiente episodio", icon: "forward.end.fill")
        nextActionButton.showsMenuAsPrimaryAction = false
        nextActionButton.addTarget(self, action: #selector(nextTapped), for: .touchUpInside)
        nextActionButton.isHidden = plan.nextLabel.isEmpty
        // Los botones quedan centrados: un hueco flexible de igual tamaño a cada lado (en vertical se quitan y se reparten a partes iguales).
        let leftGap = UIView()
        let rightGap = UIView()
        actionGaps = [leftGap, rightGap]
        for item in [leftGap, speedButton, tracksButton, nextActionButton, rightGap] {
            actionsStack.addArrangedSubview(item)
        }
        let actions = actionsStack
        actions.axis = .horizontal
        actions.alignment = .center
        actions.spacing = 28
        leftGap.widthAnchor.constraint(equalTo: rightGap.widthAnchor).isActive = true

        let bottom = UIStackView(arrangedSubviews: [progress, actions])
        bottom.axis = .vertical
        bottom.alignment = .fill
        bottom.spacing = 6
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
        let skipBottomConstraint = skipStack.bottomAnchor.constraint(equalTo: guide.bottomAnchor, constant: -112)
        skipBottom = skipBottomConstraint
        NSLayoutConstraint.activate([
            skipBottomConstraint,
            topShade.topAnchor.constraint(equalTo: controls.topAnchor),
            topShade.leadingAnchor.constraint(equalTo: controls.leadingAnchor),
            topShade.trailingAnchor.constraint(equalTo: controls.trailingAnchor),
            topShade.heightAnchor.constraint(equalToConstant: 150),
            bottomShade.bottomAnchor.constraint(equalTo: controls.bottomAnchor),
            bottomShade.leadingAnchor.constraint(equalTo: controls.leadingAnchor),
            bottomShade.trailingAnchor.constraint(equalTo: controls.trailingAnchor),
            bottomShade.heightAnchor.constraint(equalToConstant: 230),
            skipStack.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -24),
            top.topAnchor.constraint(equalTo: guide.topAnchor, constant: 12),
            top.leadingAnchor.constraint(equalTo: guide.leadingAnchor, constant: 20),
            top.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -20),
            centerStack.centerXAnchor.constraint(equalTo: controls.centerXAnchor),
            centerStack.centerYAnchor.constraint(equalTo: controls.centerYAnchor),
            bottom.leadingAnchor.constraint(equalTo: guide.leadingAnchor, constant: 20),
            bottom.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -20),
            bottom.bottomAnchor.constraint(equalTo: guide.bottomAnchor, constant: -10),
            spinner.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            spinner.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            spinner.widthAnchor.constraint(equalToConstant: 72),
            spinner.heightAnchor.constraint(equalToConstant: 72),
        ])
    }

    /// Mientras el vídeo carga se enseña solo la rueda roja en el centro; los botones grandes vuelven al empezar.
    private func setLoading(_ loading: Bool) {
        if loading {
            spinner.startAnimating()
        } else {
            spinner.stopAnimating()
        }
        UIView.animate(withDuration: 0.15) {
            self.centerStack.alpha = loading ? 0 : 1
        }
        centerStack.isUserInteractionEnabled = !loading
    }

    // MARK: - Avisos breves

    private func buildToast() {
        toastContainer.translatesAutoresizingMaskIntoConstraints = false
        toastContainer.backgroundColor = UIColor.black.withAlphaComponent(0.75)
        toastContainer.layer.cornerRadius = 18
        toastContainer.layer.borderWidth = 1
        toastContainer.layer.borderColor = UIColor.white.withAlphaComponent(0.25).cgColor
        toastContainer.alpha = 0
        toastContainer.isUserInteractionEnabled = false
        toastLabel.translatesAutoresizingMaskIntoConstraints = false
        toastLabel.textColor = .white
        toastLabel.font = .systemFont(ofSize: 14, weight: .bold)
        toastLabel.textAlignment = .center
        toastLabel.numberOfLines = 2
        toastContainer.addSubview(toastLabel)
        view.addSubview(toastContainer)
        let guide = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            toastLabel.topAnchor.constraint(equalTo: toastContainer.topAnchor, constant: 9),
            toastLabel.bottomAnchor.constraint(equalTo: toastContainer.bottomAnchor, constant: -9),
            toastLabel.leadingAnchor.constraint(equalTo: toastContainer.leadingAnchor, constant: 16),
            toastLabel.trailingAnchor.constraint(equalTo: toastContainer.trailingAnchor, constant: -16),
            toastContainer.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            toastContainer.topAnchor.constraint(equalTo: guide.topAnchor, constant: 70),
            toastContainer.widthAnchor.constraint(lessThanOrEqualTo: view.widthAnchor, multiplier: 0.8),
        ])
    }

    private func toast(_ text: String, seconds: Double = 3.5) {
        toastWork?.cancel()
        toastLabel.text = text
        UIView.animate(withDuration: 0.2) { self.toastContainer.alpha = 1 }
        let work = DispatchWorkItem { [weak self] in
            UIView.animate(withDuration: 0.3) { self?.toastContainer.alpha = 0 }
        }
        toastWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds, execute: work)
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
        config.titleTextAttributesTransformer = UIConfigurationTextAttributesTransformer { attributes in
            var updated = attributes
            updated.font = UIFont.systemFont(ofSize: 15, weight: .bold)
            return updated
        }
        let button = UIButton(configuration: config)
        button.alpha = 0
        button.isHidden = true
        button.addTarget(self, action: #selector(skipTapped(_:)), for: .touchUpInside)
        return button
    }

    private func buildSkipButtons() {
        recapSlot = SkipSlot(button: makeSkipButton(title: "Saltar resumen"))
        introSlot = SkipSlot(button: makeSkipButton(title: "Saltar introducción"))
        fixedSlot = SkipSlot(button: makeSkipButton(title: "Saltar introducción"))
        for slot in [recapSlot!, introSlot!, fixedSlot!] { skipStack.addArrangedSubview(slot.button) }
        nextButton = makeNextButton()
        skipStack.addArrangedSubview(nextButton)
    }

    // MARK: - Siguiente episodio

    /// Botón blanco "Siguiente episodio" como el de Netflix: sale cuando empiezan los créditos y se queda hasta el final.
    private func makeNextButton() -> UIButton {
        var config = UIButton.Configuration.filled()
        config.title = "Siguiente episodio"
        config.subtitle = plan.nextLabel
        config.image = UIImage(systemName: "forward.end.fill")
        config.imagePadding = 12
        config.titleAlignment = .leading
        config.cornerStyle = .capsule
        config.baseBackgroundColor = .white
        config.baseForegroundColor = .black
        config.contentInsets = NSDirectionalEdgeInsets(top: 12, leading: 22, bottom: 12, trailing: 24)
        config.titleTextAttributesTransformer = UIConfigurationTextAttributesTransformer { attributes in
            var updated = attributes
            updated.font = UIFont.systemFont(ofSize: 16, weight: .heavy)
            return updated
        }
        config.subtitleTextAttributesTransformer = UIConfigurationTextAttributesTransformer { attributes in
            var updated = attributes
            updated.font = UIFont.systemFont(ofSize: 12, weight: .semibold)
            return updated
        }
        let button = UIButton(configuration: config)
        button.alpha = 0
        button.isHidden = true
        addPressFeedback(button)
        button.addTarget(self, action: #selector(nextTapped), for: .touchUpInside)
        return button
    }

    /// Desde cuándo se enseña el botón: los créditos (si hay dato fiable), o el último minuto del vídeo.
    private func nextStartMs() -> Int? {
        guard !plan.nextLabel.isEmpty else { return nil }
        let total = Int(media.length.intValue)
        if plan.creditsStart > 0, total <= 0 || plan.creditsStart >= total / 2 { return plan.creditsStart }
        if total > 180_000 { return total - 60_000 }
        return nil
    }

    private func updateNextButton(elapsedMs: Int, force: Bool = false) {
        guard let start = nextStartMs() else {
            setNextVisible(false)
            return
        }
        setNextVisible(force || elapsedMs >= start)
    }

    private func setNextVisible(_ show: Bool) {
        guard show != nextVisible else { return }
        nextVisible = show
        if show { nextButton.isHidden = false }
        UIView.animate(withDuration: 0.3, animations: { self.nextButton.alpha = show ? 1 : 0 }) { _ in
            if !self.nextVisible { self.nextButton.isHidden = true }
        }
    }

    private func resetNextButton() {
        nextBusy = false
        nextButton.isEnabled = true
        nextButton.configuration?.title = "Siguiente episodio"
        nextButton.configuration?.subtitle = plan.nextLabel
        nextActionButton.isEnabled = true
        nextActionButton.configuration?.title = "Siguiente episodio"
    }

    @objc private func nextTapped() {
        guard !nextBusy else { return }
        nextBusy = true
        nextButton.isEnabled = false
        nextButton.configuration?.title = "Buscando…"
        nextActionButton.isEnabled = false
        nextActionButton.configuration?.title = "Buscando…"
        // El episodio que se deja se da por visto (Kotlin guarda "el siguiente" como lo próximo por ver).
        reportProgress(finished: true)
        onNext?()
    }

    /// Kotlin avisa de algo (por ejemplo, que no hay más episodios): se enseña y el botón vuelve a poder pulsarse.
    func handleNotice(_ text: String) {
        toast(text, seconds: 4)
        if nextBusy { resetNextButton() }
    }

    /// Cambia al episodio siguiente dentro del mismo reproductor, sin cerrar la pantalla.
    func switchTo(url newURL: URL, title: String, plan newPlan: PlaybackPlan) {
        closeTracksPanel(showControls: false)
        player.stop()
        titleText = title
        titleLabel.text = title
        subtitleLabel.text = newPlan.subtitle
        subtitleLabel.isHidden = newPlan.subtitle.isEmpty
        media = VLCMedia(url: newURL)

        started = false
        lastTime = -1
        stalledTicks = 0
        tick = 0
        resumeApplied = newPlan.startMs <= 0
        seekTries = 0
        durationReported = false
        tracksChosen = false
        tracksTries = 0
        for slot in [recapSlot!, introSlot!, fixedSlot!] {
            slot.startMs = -1
            slot.endMs = -1
            slot.fixedJumpSec = nil
            slot.dismissed = false
            slot.visible = false
            slot.visibleTicks = 0
            slot.button.alpha = 0
            slot.button.isHidden = true
        }
        nextVisible = false
        nextButton.alpha = 0
        nextButton.isHidden = true
        applyPlan(newPlan)
        resetNextButton()

        setLoading(true)
        setControls(visible: true)
        player.media = media
        player.play()
    }

    /// Aplica los tiempos de saltar (al abrir, y otra vez si Kotlin manda unos más ajustados a esta versión del vídeo).
    func applyPlan(_ newPlan: PlaybackPlan) {
        plan = newPlan
        if !nextBusy { nextButton.configuration?.subtitle = newPlan.nextLabel }
        nextActionButton.isHidden = newPlan.nextLabel.isEmpty
        if let recap = newPlan.recap {
            recapSlot.startMs = recap.start
            recapSlot.endMs = recap.end
        }
        if let intro = newPlan.intro {
            introSlot.startMs = intro.start
            introSlot.endMs = intro.end
        }
        if newPlan.recap == nil && newPlan.intro == nil && newPlan.fallbackSkipSec > 0 {
            // Sin datos de la serie: salto fijo, solo si el usuario lo activó en Ajustes.
            fixedSlot.startMs = 5_000
            fixedSlot.endMs = 3_600_000
            fixedSlot.fixedJumpSec = newPlan.fallbackSkipSec
        } else {
            fixedSlot.startMs = -1
            fixedSlot.endMs = -1
        }
    }

    /// Cada medio segundo: enseña el botón cuando empieza su tramo, y lo quita al pulsarlo, al acabar el tramo o a los 10 s.
    private func updateSkipButtons(elapsedMs: Int) {
        for slot in [recapSlot!, introSlot!, fixedSlot!] where slot.hasData {
            if slot.dismissed {
                // Si el usuario retrocede antes del tramo, el botón vuelve a poder salir.
                if elapsedMs < slot.startMs - 2_000 { slot.dismissed = false }
                continue
            }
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
        let slots = [recapSlot!, introSlot!, fixedSlot!]
        guard let slot = slots.first(where: { $0.button === sender }) else { return }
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

    @objc private func singleTapped() {
        pendingToggle?.cancel()
        if !controlsVisible {
            // Respuesta inmediata: nada de esperar a ver si es un doble toque.
            setControls(visible: true)
            return
        }
        let work = DispatchWorkItem { [weak self] in
            guard let self = self else { return }
            // Si justo fue un doble toque (salto de 10 s), los controles se quedan como están.
            if Date().timeIntervalSince(self.lastDoubleTap) < 0.6 { return }
            self.setControls(visible: false)
        }
        pendingToggle = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.28, execute: work)
    }

    private func setControls(visible: Bool) {
        controlsVisible = visible
        controls.isUserInteractionEnabled = visible
        UIView.animate(withDuration: 0.25, delay: 0,
                       options: [.beginFromCurrentState, .curveEaseInOut, .allowUserInteraction]) {
            self.controls.alpha = visible ? 1 : 0
        }
        if visible { scheduleHide() }
    }

    private func scheduleHide() {
        hideWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, self.player.isPlaying, self.tracksPanel == nil else { return }
            self.setControls(visible: false)
        }
        hideWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 4, execute: work)
    }

    @objc private func doubleTapped(_ gesture: UITapGestureRecognizer) {
        lastDoubleTap = Date()
        pendingToggle?.cancel()
        if gesture.location(in: view).x < view.bounds.midX {
            player.jumpBackward(10)
            toast("−10 s", seconds: 0.8)
        } else {
            player.jumpForward(10)
            toast("+10 s", seconds: 0.8)
        }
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
        // Solo se cambia el icono cuando de verdad cambia (antes se reponía cada 0,5 s y podía pisar un toque).
        let icon = player.isPlaying ? "pause.fill" : "play.fill"
        if icon != shownIcon {
            shownIcon = icon
            UIView.transition(with: playButton, duration: 0.18, options: [.transitionCrossDissolve, .allowUserInteraction]) {
                self.playButton.setImage(self.symbol(icon, size: 48), for: .normal)
            }
        }

        // La rueda de carga: gira hasta que el vídeo avanza, y vuelve a girar solo si se queda parado.
        let now = player.time.intValue
        if player.isPlaying && now != lastTime && now > 0 {
            started = true
            stalledTicks = 0
            if spinner.isAnimating { setLoading(false) }
        } else if started && player.isPlaying {
            stalledTicks += 1
            if stalledTicks >= 3 && !spinner.isAnimating { setLoading(true) }
        } else if started && !player.isPlaying && spinner.isAnimating {
            setLoading(false)
        }
        lastTime = now

        applyResumeIfNeeded(now: Int(now))
        if started && resumeApplied {
            updateSkipButtons(elapsedMs: Int(now))
            updateNextButton(elapsedMs: Int(now))
        }
        if started { chooseTracksIfNeeded() }

        let total = Int(media.length.intValue)
        if total > 0 && !durationReported {
            durationReported = true
            onDuration?(total)
        }

        tick += 1
        if tick % 10 == 0, player.isPlaying { reportProgress() }

        guard !scrubbing, total > 0 else { return }
        slider.value = player.position
        elapsedLabel.text = format(Int(now))
        remainingLabel.text = "-" + format(total - Int(now))
    }

    // MARK: - Audio, subtítulos y velocidad

    private func matches(_ text: String, _ pattern: String) -> Bool {
        text.range(of: pattern, options: [.regularExpression, .caseInsensitive]) != nil
    }

    /// 3 = castellano claro, 2 = español, 1 = español latino, 0 = otro idioma.
    private func spanishScore(_ name: String) -> Int {
        if matches(name, "castellano|castilian|spain|españa|es-es|iberi|europe") { return 3 }
        if matches(name, "latino|latin|es-419|es-mx|mexic|latam") { return 1 }
        if matches(name, "spanish|español|espanol|\\bspa\\b|\\bes\\b|\\besp\\b") { return 2 }
        return 0
    }

    /// Nada más empezar: pone el audio en castellano si el vídeo lo trae; si no, avisa y (si se pidió) activa los subtítulos.
    private func chooseTracksIfNeeded() {
        guard !tracksChosen, plan.audioLang == "es" else { return }
        tracksTries += 1
        let names = (player.audioTrackNames as? [String]) ?? []
        let indexes = (player.audioTrackIndexes as? [NSNumber]) ?? []
        // Las pistas tardan un poco en aparecer; se espera hasta unos 10 segundos.
        guard names.count > 1 || tracksTries > 20 else { return }
        tracksChosen = true

        var best: (score: Int, name: String, index: Int32)?
        for (name, index) in zip(names, indexes) where index.int32Value >= 0 {
            let score = spanishScore(name)
            if score > 0, score > (best?.score ?? 0) { best = (score, name, index.int32Value) }
        }
        if let best = best {
            if player.currentAudioTrackIndex != best.index { player.currentAudioTrackIndex = best.index }
            toast(best.score == 1 ? "Audio en español latino" : "Audio en castellano")
            return
        }
        // No hay audio en español: se avisa y, si se pidió, se ponen subtítulos en español.
        if plan.subsFallback, enableSpanishSubtitles() {
            toast("Esta fuente no trae audio en castellano · subtítulos en español activados", seconds: 5)
        } else if plan.subsFallback, let ask = onNeedSubtitles {
            // Ni audio ni subtítulos en español dentro del vídeo: se buscan subtítulos en internet.
            toast("Sin audio en castellano · buscando subtítulos en español…", seconds: 6)
            ask()
        } else {
            toast("Esta fuente no trae audio en castellano · prueba otra de la lista", seconds: 5)
        }
    }

    /// Kotlin ha descargado unos subtítulos en español: se cargan en el vídeo y se activan.
    func attachSubtitle(path: String) {
        let file = URL(fileURLWithPath: path)
        _ = player.addPlaybackSlave(file, type: .subtitle, enforce: true)
        toast("Subtítulos en español activados", seconds: 4)
    }

    private func enableSpanishSubtitles() -> Bool {
        let names = (player.videoSubTitlesNames as? [String]) ?? []
        let indexes = (player.videoSubTitlesIndexes as? [NSNumber]) ?? []
        var best: (score: Int, index: Int32)?
        for (name, index) in zip(names, indexes) where index.int32Value >= 0 {
            // Entre los de español, los "forzados" y los de personas sordas se dejan para el final.
            var score = spanishScore(name) * 10
            if score == 0 { continue }
            if matches(name, "forced|forzad|sdh|hearing") { score -= 5 }
            if score > (best?.score ?? 0) { best = (score, index.int32Value) }
        }
        guard let best = best else { return false }
        player.currentVideoSubTitleIndex = best.index
        return true
    }

    // MARK: - Panel de audio y subtítulos (superpuesto, como Netflix)

    private struct TrackEntry {
        let index: Int32
        let title: String
        let detail: String?
    }

    /// Nombres de idiomas en español para las pistas (VLC los da en inglés: "Track 2 - [English]").
    private func languageName(_ raw: String) -> String {
        let table: [String: String] = [
            "english": "Inglés", "spanish": "Español", "castilian": "Castellano", "french": "Francés",
            "german": "Alemán", "italian": "Italiano", "portuguese": "Portugués", "japanese": "Japonés",
            "korean": "Coreano", "chinese": "Chino", "russian": "Ruso", "catalan": "Catalán",
            "arabic": "Árabe", "dutch": "Neerlandés", "polish": "Polaco", "turkish": "Turco",
            "hindi": "Hindi", "swedish": "Sueco", "danish": "Danés", "norwegian": "Noruego",
            "finnish": "Finlandés", "greek": "Griego", "hebrew": "Hebreo", "czech": "Checo",
            "hungarian": "Húngaro", "romanian": "Rumano", "ukrainian": "Ucraniano", "thai": "Tailandés",
            "indonesian": "Indonesio", "vietnamese": "Vietnamita", "undetermined": "Sin determinar",
        ]
        let key = raw.trimmingCharacters(in: .whitespaces).lowercased()
        return table[key] ?? raw
    }

    /// "Track 2 - [English]" → título "Inglés", detalle "Track 2 - [English]".
    private func entry(name: String, index: Int32, disabledTitle: String?) -> TrackEntry {
        if index < 0, let disabledTitle = disabledTitle { return TrackEntry(index: index, title: disabledTitle, detail: nil) }
        var language: String?
        if let open = name.firstIndex(of: "["), let close = name.firstIndex(of: "]"), open < close {
            language = String(name[name.index(after: open)..<close])
        } else if !name.lowercased().hasPrefix("track") {
            language = name.components(separatedBy: " - ").last
        }
        if let language = language, !language.isEmpty {
            let pretty = languageName(language.components(separatedBy: " ").first ?? language)
            return TrackEntry(index: index, title: pretty == language.components(separatedBy: " ").first ? language : pretty, detail: name)
        }
        return TrackEntry(index: index, title: name, detail: nil)
    }

    private func audioEntries() -> [TrackEntry] {
        let names = (player.audioTrackNames as? [String]) ?? []
        let indexes = (player.audioTrackIndexes as? [NSNumber]) ?? []
        return zip(names, indexes).map { entry(name: $0, index: $1.int32Value, disabledTitle: "Desactivado") }
    }

    private func subtitleEntries() -> [TrackEntry] {
        let names = (player.videoSubTitlesNames as? [String]) ?? []
        let indexes = (player.videoSubTitlesIndexes as? [NSNumber]) ?? []
        return zip(names, indexes).map { entry(name: $0, index: $1.int32Value, disabledTitle: "Desactivados") }
    }

    @objc private func showTracksPanel() {
        guard tracksPanel == nil else { return }
        hideWork?.cancel()
        pendingToggle?.cancel()

        let panel = UIView()
        panel.translatesAutoresizingMaskIntoConstraints = false
        panel.backgroundColor = UIColor.black.withAlphaComponent(0.82)
        panel.alpha = 0
        view.addSubview(panel)
        NSLayoutConstraint.activate([
            panel.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            panel.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            panel.topAnchor.constraint(equalTo: view.topAnchor),
            panel.bottomAnchor.constraint(equalTo: view.bottomAnchor),
        ])

        let columns = UIStackView()
        columns.distribution = .fillEqually
        columns.spacing = 36
        columns.translatesAutoresizingMaskIntoConstraints = false
        panel.addSubview(columns)
        let guide = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            columns.leadingAnchor.constraint(equalTo: guide.leadingAnchor, constant: 36),
            columns.trailingAnchor.constraint(equalTo: guide.trailingAnchor, constant: -36),
            columns.topAnchor.constraint(equalTo: guide.topAnchor, constant: 28),
            columns.bottomAnchor.constraint(equalTo: guide.bottomAnchor, constant: -56),
        ])
        panelStack = columns

        let hint = UILabel()
        hint.text = "Toca una zona sin texto para volver a la película"
        hint.textColor = UIColor.white.withAlphaComponent(0.55)
        hint.font = .systemFont(ofSize: 14, weight: .medium)
        hint.textAlignment = .center
        hint.translatesAutoresizingMaskIntoConstraints = false
        panel.addSubview(hint)
        NSLayoutConstraint.activate([
            hint.centerXAnchor.constraint(equalTo: panel.centerXAnchor),
            hint.bottomAnchor.constraint(equalTo: guide.bottomAnchor, constant: -18),
        ])

        // Un toque en cualquier sitio que no sea una fila cierra el panel.
        let tap = UITapGestureRecognizer(target: self, action: #selector(tracksPanelTapped))
        tap.delegate = self
        panel.addGestureRecognizer(tap)
        panelTap = tap

        tracksPanel = panel
        fillTracksPanel()
        layoutPanelAxis()

        // Los controles se apartan mientras el panel está abierto.
        UIView.animate(withDuration: 0.25) {
            panel.alpha = 1
            self.controls.alpha = 0
        }
    }

    /// Llena las dos columnas con las pistas actuales (se vuelve a llamar al elegir, para mover la marca roja).
    private func fillTracksPanel() {
        guard let columns = panelStack else { return }
        for item in columns.arrangedSubviews {
            columns.removeArrangedSubview(item)
            item.removeFromSuperview()
        }
        let audio = audioEntries()
        let subtitles = subtitleEntries()
        columns.addArrangedSubview(makeTrackColumn(
            title: "Audio",
            entries: audio,
            current: player.currentAudioTrackIndex,
            empty: "Sin pistas de audio todavía"
        ) { [weak self] index in
            self?.player.currentAudioTrackIndex = index
            self?.fillTracksPanel()
        })
        columns.addArrangedSubview(makeTrackColumn(
            title: "Subtítulos",
            entries: subtitles,
            current: player.currentVideoSubTitleIndex,
            empty: "Este vídeo no tiene subtítulos"
        ) { [weak self] index in
            self?.player.currentVideoSubTitleIndex = index
            self?.fillTracksPanel()
        })
    }

    private func makeTrackColumn(title: String, entries: [TrackEntry], current: Int32,
                                 empty: String, onPick: @escaping (Int32) -> Void) -> UIView {
        let heading = UILabel()
        heading.text = title
        heading.textColor = .white
        heading.font = .systemFont(ofSize: 26, weight: .heavy)

        let rows = UIStackView()
        rows.axis = .vertical
        rows.spacing = 4
        rows.translatesAutoresizingMaskIntoConstraints = false

        if entries.isEmpty {
            let none = UILabel()
            none.text = empty
            none.textColor = UIColor.white.withAlphaComponent(0.55)
            none.font = .systemFont(ofSize: 16)
            none.numberOfLines = 0
            rows.addArrangedSubview(none)
        }
        for item in entries {
            let row = TrackRow(title: item.title, detail: item.detail, selected: item.index == current, accent: netflixRed)
            let index = item.index
            row.addAction(UIAction { _ in onPick(index) }, for: .touchUpInside)
            rows.addArrangedSubview(row)
        }

        let scroll = UIScrollView()
        scroll.showsVerticalScrollIndicator = false
        scroll.alwaysBounceVertical = true
        scroll.addSubview(rows)
        NSLayoutConstraint.activate([
            rows.leadingAnchor.constraint(equalTo: scroll.contentLayoutGuide.leadingAnchor),
            rows.trailingAnchor.constraint(equalTo: scroll.contentLayoutGuide.trailingAnchor),
            rows.topAnchor.constraint(equalTo: scroll.contentLayoutGuide.topAnchor),
            rows.bottomAnchor.constraint(equalTo: scroll.contentLayoutGuide.bottomAnchor),
            rows.widthAnchor.constraint(equalTo: scroll.frameLayoutGuide.widthAnchor),
        ])

        let column = UIStackView(arrangedSubviews: [heading, scroll])
        column.axis = .vertical
        column.spacing = 14
        return column
    }

    /// Dos columnas una al lado de la otra con el móvil en horizontal o el iPad; una encima de otra con el móvil en vertical.
    private func layoutPanelAxis() {
        panelStack?.axis = view.bounds.width > view.bounds.height ? .horizontal : .vertical
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        if tracksPanel != nil { layoutPanelAxis() }
        updateActionsLayout()
    }

    /// En vertical en iPhone no caben tres botones con el icono al lado del texto: el icono pasa encima y se reparten a partes iguales.
    private func updateActionsLayout() {
        let compact = view.bounds.width < 700
        guard compact != lastCompact else { return }
        lastCompact = compact
        actionsStack.distribution = compact ? .fillEqually : .fill
        actionsStack.spacing = compact ? 4 : 28
        for gap in actionGaps { gap.isHidden = compact }
        skipBottom?.constant = compact ? -150 : -112
        for button in [speedButton, tracksButton, nextActionButton] {
            guard var config = button.configuration else { continue }
            config.imagePlacement = compact ? .top : .leading
            config.imagePadding = compact ? 4 : 8
            config.titleAlignment = .center
            config.titleLineBreakMode = .byWordWrapping
            config.contentInsets = compact
                ? NSDirectionalEdgeInsets(top: 6, leading: 2, bottom: 6, trailing: 2)
                : NSDirectionalEdgeInsets(top: 8, leading: 10, bottom: 8, trailing: 10)
            let size: CGFloat = compact ? 12 : 15
            config.titleTextAttributesTransformer = UIConfigurationTextAttributesTransformer { attributes in
                var updated = attributes
                updated.font = UIFont.systemFont(ofSize: size, weight: .bold)
                return updated
            }
            button.configuration = config
        }
    }

    @objc private func tracksPanelTapped() {
        closeTracksPanel(showControls: true)
    }

    private func closeTracksPanel(showControls: Bool) {
        guard let panel = tracksPanel else { return }
        tracksPanel = nil
        panelTap = nil
        panelStack = nil
        UIView.animate(withDuration: 0.2, animations: {
            panel.alpha = 0
        }, completion: { _ in
            panel.removeFromSuperview()
        })
        if showControls {
            controlsVisible = true
            controls.isUserInteractionEnabled = true
            UIView.animate(withDuration: 0.25) { self.controls.alpha = 1 }
            scheduleHide()
        }
    }

    private func speedActions() -> [UIAction] {
        let speeds: [(String, Float)] = [("0,5×", 0.5), ("0,75×", 0.75), ("1× (normal)", 1.0), ("1,25×", 1.25), ("1,5×", 1.5), ("2×", 2.0)]
        return speeds.map { label, value in
            UIAction(title: label, state: abs(player.rate - value) < 0.01 ? .on : .off) { [weak self] _ in
                guard let self = self else { return }
                self.player.rate = value
                self.speedButton.configuration?.title = "Velocidad (" + (label.components(separatedBy: " ").first ?? label) + ")"
            }
        }
    }

    // MARK: - VLCMediaPlayerDelegate

    func mediaPlayerStateChanged(_ aNotification: Notification) {
        DispatchQueue.main.async { [weak self] in
            guard let self = self else { return }
            switch self.player.state {
            case .opening:
                self.setLoading(true)
            case .buffering:
                // VLC avisa de "buffering" también mientras se reproduce: solo cuenta antes de empezar.
                if !self.started { self.setLoading(true) }
            case .playing:
                if !self.started { self.setLoading(true) }
            case .error:
                self.setLoading(false)
                self.showError()
            case .ended:
                self.setLoading(false)
                self.updateNextButton(elapsedMs: Int.max, force: true)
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
