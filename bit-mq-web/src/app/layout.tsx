import type { Metadata } from "next";
import "./globals.css";
import { ModalProvider } from "@/components/common/ModalContext";
import { AuthProvider } from "@/components/auth/AuthProvider";

export const metadata: Metadata = {
  title: "BitQuant Brain - 比特币合约智能量化终端",
  description: "抗黑天鹅事件、高阶锁盈移动止盈、多交易所与大模型量化决策系统",
};

export default function RootLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  return (
    <html lang="zh-CN">
      <body className="min-h-screen bg-[#0b0e11] text-[#eaecef]">
        <ModalProvider>
          <AuthProvider>{children}</AuthProvider>
        </ModalProvider>
      </body>
    </html>
  );
}
