import UIKit

/// 春风车况登录与设置（主页卡片 + Widget 共用）。
/// 提供：密码登录 / 粘贴 Token / 修改车名 / 显示开关。数据写入 App Group 共享区。
enum VehicleSettings {

    /// 登录对话框：与安卓一致的单窗口 + 两个 Tab（密码登录 / 粘贴 Token）。
    static func presentLogin(from host: UIViewController, completion: (() -> Void)? = nil) {
        let vc = LoginViewController()
        vc.completion = completion
        vc.modalPresentationStyle = .formSheet
        vc.preferredContentSize = CGSize(width: 440, height: 360)
        host.present(vc, animated: true)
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
