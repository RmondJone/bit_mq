export interface CheckLlmRequest {
  /**
   * 大模型厂商ID，如 GLM, DEEPSEEK, OPENAI, CLAUDE, MINIMAX, KIMI, GEMINI
   */
  provider: string;

  /**
   * 待测试的 API Key (若为空则读取后端已保存配置)
   */
  apiKey?: string;

  /**
   * 待测试的模型名称
   */
  modelName?: string;

  /**
   * 待测试的 Base URL
   */
  baseUrl?: string;
}
