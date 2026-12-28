import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { Download, LucideAngularModule, X } from 'lucide-angular';
import { storage } from '../core/utils/storage';

const DISMISS_KEY = 'ft.apkBannerDismissed';
const APK_URL = 'https://github.com/henriqueps-dev/fittrack/releases/download/widget/fittrack-widget.apk';

/** Oferece o APK do widget para quem abre o FITTRACK no Android. */
@Component({
  selector: 'app-apk-banner',
  imports: [LucideAngularModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (visible()) {
      <aside class="banner" role="region" aria-label="Baixar o widget">
        <div class="text">
          <strong>Widget para Android</strong>
          <span>Inicie o treino e marque as séries direto da tela inicial.</span>
        </div>
        <a class="btn primary sm" [href]="url"><lucide-icon [img]="icons.download" [size]="16" /> Baixar APK</a>
        <button type="button" class="icon-btn" (click)="dismiss()" aria-label="Agora não"><lucide-icon [img]="icons.x" [size]="18" /></button>
      </aside>
    }
  `,
  styles: `
    .banner {
      display: flex; align-items: center; gap: 12px; margin: 12px 16px 0; padding: 12px 8px 12px 12px;
      background: var(--surface); border: 1px solid var(--red-line); border-radius: var(--r);
    }
    @media (min-width: 1024px) { .banner { max-width: 1040px; margin: 24px auto 0; } }
    .text { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; font-size: 0.85rem; color: var(--text-2); }
    .text strong { color: var(--text); font-size: 0.95rem; }
  `,
})
export class ApkBannerComponent {
  protected readonly url = APK_URL;
  protected readonly icons = { download: Download, x: X };
  protected readonly visible = signal(/android/i.test(navigator.userAgent) && !storage.get(DISMISS_KEY, false));

  dismiss(): void {
    storage.set(DISMISS_KEY, true);
    this.visible.set(false);
  }
}
