# 沃莱 A1 体脂记录 轻量app

适用于 Android 9 及以上。通过低功耗蓝牙连接蚂蚁阿福沃莱 `AFU-WL-TZ-A1`，在手机上测量、记录和查看体重与身体成分。

[下载正式签名 APK](https://github.com/AnyJackSan/welland-a1-android/releases/latest)

## 功能

- **蓝牙称量**。读取稳定体重与阻抗，根据成员档案计算 BMI，并为 17–62 岁成员估算体脂率。缺少有效阻抗时仍可保存稳定体重。
- **身体成分详情**。根据记录中的体重和体脂率显示脂肪量、去脂体重、体水分率、水分量及基础代谢估算。已有体脂数据的历史记录也可查看这些结果。
- **个人与家庭档案**。个人手机可使用单一档案。家庭共用时，测量前确认成员，各成员的记录独立保存。
- **每日历史和趋势**。按测量时的本地日期归档，保留同日多次测量。体重和体脂趋势每天取最后一个有效值。
- **CSV 导出**。按成员导出测量时间、时区、体重、BMI、体脂及身体成分估算，便于在表格软件中整理。
- **本机记录和可选同步**。档案和记录保存在手机上。在支持 Android Health Connect 的手机上，个人模式可经授权同步新测量的体重和体脂率。

## 界面示例

下图由 App 的 Compose 界面使用演示档案和模拟称量数据渲染。

| 测量首页 | 身体成分详情 |
| :---: | :---: |
| <img src="docs/screenshots/measurement.png" width="280" alt="测量首页显示最近体重、体脂率和体水分率"> | <img src="docs/screenshots/body-composition.png" width="280" alt="身体成分详情显示脂肪量、去脂体重、水分和基础代谢"> |
| **每日记录** | **家庭档案** |
| <img src="docs/screenshots/history.png" width="280" alt="每日记录显示体重趋势和按日期分组的测量记录"> | <img src="docs/screenshots/profiles.png" width="280" alt="家庭档案列出独立成员和使用模式"> |

## 致谢

感谢 Mzdyl 公开沃莱 A1 的蓝牙数据获取方案，为本项目读取体重和阻抗提供了参考。 [ant-afu-welland-scale](https://github.com/Mzdyl/ant-afu-welland-scale)
