import UIKit

/// 春风车况登录与设置（主页卡片 + Widget 共用）。
/// 提供：密码登录 / 粘贴 Token / 修改车名 / 显示开关。数据写入 App Group 共享区。
enum VehicleSettings {

    /// 在给定控制器上弹出登录对话框（密码登录 / 粘贴 Token 两种）。
    static func presentLogin(from host: UIViewController, completion: (() -> Void)? = nil) {
        let sheet = UIAlertController(title: "春风车况登录", message: "选择登录方式", preferredStyle: .actionSheet)
        sheet.popoverPresentationController?.sourceView = host.view
        sheet.popoverPresentationController?.sourceRect = CGRect(x: host.view.bounds.midX, y: host.view.bounds.midY, width: 1, height: 1)
        sheet.addAction(UIAlertAction(title: "手机号 + 密码登录", style: .default) { _ in
            presentPasswordLogin(from: host, completion: completion)
        })
        sheet.addAction(UIAlertAction(title: "粘贴 Cookie / Token", style: .default) { _ in
            presentTokenLogin(from: host, completion: completion)
        })
        sheet.addAction(UIAlertAction(title: "取消", style: .cancel))
        host.present(sheet, animated: true)
    }

    private static func presentTokenLogin(from host: UIViewController, completion: (() -> Void)?) {
        let alert = UIAlertController(title: "粘贴 Cookie / Token",
            message: "从抓包工具复制完整 Cookie 整串粘贴，需包含 ticket 和 user_id。", preferredStyle: .alert)
        alert.addTextField { tf in
            tf.placeholder = "ticket=TK-...; user_id=..."
            tf.text = CfMotoApi.getToken()
            tf.font = .systemFont(ofSize: 13)
        }
        alert.addAction(UIAlertAction(title: "取消", style: .cancel))
        alert.addAction(UIAlertAction(title: "保存", style: .default) { _ in
            let token = alert.textFields?[0].text ?? ""
            if token.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                host.present(Self.message("Token 不能为空"), animated: true); return
            }
            CfMotoApi.saveToken(token)
            completion?()
        })
        host.present(alert, animated: true)
    }

    private static func presentPasswordLogin(from host: UIViewController, completion: (() -> Void)?) {
        let alert = UIAlertController(title: "密码登录",
            message: "使用春风 App 注册手机号与登录密码（非短信验证码）。", preferredStyle: .alert)
        alert.addTextField { $0.placeholder = "手机号"; $0.keyboardType = .phonePad }
        alert.addTextField { $0.placeholder = "登录密码"; $0.isSecureTextEntry = true }
        alert.addAction(UIAlertAction(title: "取消", style: .cancel))
        alert.addAction(UIAlertAction(title: "登录", style: .default) { _ in
            let phone = alert.textFields?[0].text ?? ""
            let password = alert.textFields?[1].text ?? ""
            guard !phone.isEmpty, !password.isEmpty else {
                host.present(Self.message("请输入手机号和密码"), animated: true); return
            }
            let hud = Self.message("登录中…", wait: true)
            host.present(hud, animated: true)
            DispatchQueue.global(qos: .userInitiated).async {
                do {
                    _ = try CfMotoApi.loginByPhone(phone.trimmingCharacters(in: .whitespaces), password)
                    DispatchQueue.main.async { hud.dismiss(animated: true) { completion?() } }
                } catch {
                    DispatchQueue.main.async { hud.dismiss(animated: true) { host.present(Self.message("登录失败：\(error.localizedDescription)"), animated: true) } }
                }
            }
        })
        host.present(alert, animated: true)
    }

    static func presentRename(from host: UIViewController, completion: (() -> Void)? = nil) {
        let alert = UIAlertController(title: "车辆名称", message: "留空则使用接口代号映射名（cf400-10 → 450CLC）。", preferredStyle: .alert)
        alert.addTextField { tf in
            tf.placeholder = "自定义名称"; tf.text = CfMotoApi.getCustomName()
        }
        alert.addAction(UIAlertAction(title: "还原默认", style: .default) { _ in
            CfMotoApi.saveCustomName(""); completion?()
        })
        alert.addAction(UIAlertAction(title: "取消", style: .cancel))
        alert.addAction(UIAlertAction(title: "保存", style: .default) { _ in
            CfMotoApi.saveCustomName(alert.textFields?[0].text ?? "")
            completion?()
        })
        host.present(alert, animated: true)
    }

    private static func message(_ text: String, wait: Bool = false) -> UIAlertController {
        let a = UIAlertController(title: nil, message: text, preferredStyle: .alert)
        if !wait { a.addAction(UIAlertAction(title: "好", style: .default)) }
        return a
    }
}
