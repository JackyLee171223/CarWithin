import UIKit

/// 春风车况登录窗口：与 Android LoginDialog 一致的单窗口 + 两个 Tab（密码登录 / 粘贴 Token）。
/// 密码登录走 CfMotoApi.loginByPhone；粘贴 Token 直接存完整 Cookie。
final class LoginViewController: UIViewController, UITextFieldDelegate {

    var completion: (() -> Void)?

    private var loginTab = 0  // 0=密码登录, 1=粘贴 Token
    private let titleLabel = UILabel()
    private let tabPassword = UIButton(type: .system)
    private let tabToken = UIButton(type: .system)
    private let phoneField = UITextField()
    private let passwordField = UITextField()
    private let tokenField = UITextView()
    private let hintLabel = UILabel()
    private let errorLabel = UILabel()
    private let cancelButton = UIButton(type: .system)
    private let okButton = UIButton(type: .system)
    private let busyIndicator = UIActivityIndicatorView(style: .medium)

    private let ink = UIColor.label
    private let sub = UIColor.secondaryLabel
    private let accent = UIColor.systemBlue

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        loginTab = CfMotoApi.getToken().trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? 0 : 1

        titleLabel.text = "春风车况登录"
        titleLabel.font = .systemFont(ofSize: 17, weight: .bold)
        titleLabel.textAlignment = .center

        tabPassword.setTitle("密码登录", for: .normal)
        tabToken.setTitle("粘贴 Token", for: .normal)
        tabPassword.addTarget(self, action: #selector(selectPassword), for: .touchUpInside)
        tabToken.addTarget(self, action: #selector(selectToken), for: .touchUpInside)

        styleField(phoneField, placeholder: "手机号")
        phoneField.keyboardType = .phonePad
        styleField(passwordField, placeholder: "登录密码")
        passwordField.isSecureTextEntry = true

        tokenField.font = .systemFont(ofSize: 13)
        tokenField.layer.cornerRadius = 6
        tokenField.layer.borderWidth = 1
        tokenField.layer.borderColor = UIColor.separator.cgColor
        tokenField.backgroundColor = .secondarySystemBackground
        tokenField.text = CfMotoApi.getToken()
        tokenField.textContainerInset = UIEdgeInsets(top: 8, left: 8, bottom: 8, right: 8)

        hintLabel.font = .systemFont(ofSize: 11)
        hintLabel.textColor = sub
        hintLabel.numberOfLines = 0

        errorLabel.font = .systemFont(ofSize: 12)
        errorLabel.textColor = .systemRed
        errorLabel.numberOfLines = 0

        cancelButton.setTitle("取消", for: .normal)
        cancelButton.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        okButton.setTitle("确定", for: .normal)
        okButton.titleLabel?.font = .systemFont(ofSize: 15, weight: .semibold)
        okButton.addTarget(self, action: #selector(okTapped), for: .touchUpInside)

        let tabRow = UIStackView(arrangedSubviews: [tabPassword, tabToken])
        tabRow.axis = .horizontal; tabRow.distribution = .fillEqually; tabRow.spacing = 8
        let inputStack = UIStackView(arrangedSubviews: [phoneField, passwordField, tokenField])
        inputStack.axis = .vertical; inputStack.spacing = 10
        let btnRow = UIStackView(arrangedSubviews: [cancelButton, busyIndicator, okButton])
        btnRow.axis = .horizontal; btnRow.spacing = 12; btnRow.alignment = .center

        let root = UIStackView(arrangedSubviews: [titleLabel, tabRow, inputStack, hintLabel, errorLabel, btnRow])
        root.axis = .vertical; root.spacing = 12
        root.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(root)
        NSLayoutConstraint.activate([
            root.topAnchor.constraint(equalTo: view.topAnchor, constant: 20),
            root.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 20),
            root.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -20),
            root.bottomAnchor.constraint(lessThanOrEqualTo: view.bottomAnchor, constant: -20),
            phoneField.heightAnchor.constraint(equalToConstant: 40),
            passwordField.heightAnchor.constraint(equalToConstant: 40),
            tokenField.heightAnchor.constraint(equalToConstant: 100),
        ])
        updateTab()
    }

    private func styleField(_ tf: UITextField, placeholder: String) {
        tf.placeholder = placeholder
        tf.font = .systemFont(ofSize: 14)
        tf.borderStyle = .roundedRect
        tf.backgroundColor = .secondarySystemBackground
        tf.autocapitalizationType = .none
        tf.autocorrectionType = .no
        tf.delegate = self
    }

    @objc private func selectPassword() { loginTab = 0; updateTab() }
    @objc private func selectToken() { loginTab = 1; updateTab() }

    private func updateTab() {
        errorLabel.text = nil
        phoneField.isHidden = loginTab != 0
        passwordField.isHidden = loginTab != 0
        tokenField.isHidden = loginTab != 1
        hintLabel.text = loginTab == 0
            ? "使用春风 App 注册手机号与登录密码（非短信验证码）。"
            : "从抓包工具复制完整 Cookie 整串粘贴，需包含 ticket 和 user_id。"
        tabPassword.tintColor = loginTab == 0 ? accent : sub
        tabToken.tintColor = loginTab == 1 ? accent : sub
        tabPassword.titleLabel?.font = .systemFont(ofSize: 15, weight: loginTab == 0 ? .semibold : .regular)
        tabToken.titleLabel?.font = .systemFont(ofSize: 15, weight: loginTab == 1 ? .semibold : .regular)
    }

    @objc private func cancelTapped() { dismiss(animated: true) }

    @objc private func okTapped() {
        errorLabel.text = nil
        if loginTab == 1 {
            let token = tokenField.text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !token.isEmpty else { errorLabel.text = "Token 不能为空"; return }
            CfMotoApi.saveToken(token)
            dismiss(animated: true) { [weak self] in self?.completion?() }
        } else {
            let phone = phoneField.text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let password = passwordField.text ?? ""
            guard !phone.isEmpty && !password.isEmpty else { errorLabel.text = "请输入手机号和密码"; return }
            setBusy(true)
            DispatchQueue.global(qos: .userInitiated).async {
                do {
                    _ = try CfMotoApi.loginByPhone(phone, password)
                    DispatchQueue.main.async { [weak self] in
                        self?.setBusy(false)
                        self?.dismiss(animated: true) { self?.completion?() }
                    }
                } catch {
                    DispatchQueue.main.async { [weak self] in
                        self?.setBusy(false)
                        self?.errorLabel.text = "登录失败：\(error.localizedDescription)"
                    }
                }
            }
        }
    }

    private func setBusy(_ on: Bool) {
        if on { busyIndicator.startAnimating() } else { busyIndicator.stopAnimating() }
        okButton.isEnabled = !on
        cancelButton.isEnabled = !on
    }

    func textFieldShouldReturn(_ textField: UITextField) -> Bool {
        textField.resignFirstResponder()
        return true
    }
}
