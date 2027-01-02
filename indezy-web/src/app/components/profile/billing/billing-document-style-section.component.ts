import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';

/**
 * Document branding and layout controls extracted from {@link ProfileBillingComponent}: logo upload/placement,
 * theme, bundled/custom font, letterhead PDF + margins, accent colour, header/footer page zones, and quote style.
 */
@Component({
  selector: 'app-billing-document-style-section',
  imports: [
    ReactiveFormsModule,
    MatButtonModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
    TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./profile-billing.component.scss'],
  template: `
    <div [formGroup]="form">
      <div class="logo" data-billing-logo>
        <span class="logo-label">{{ 'profile.billing.logo' | translate }}</span>
        @if (logoUrl) {
          <img [src]="logoUrl" [alt]="'profile.billing.logoAlt' | translate" data-billing-logo-preview>
        }
        <input #logoInput type="file" hidden accept="image/png,image/jpeg" (change)="logoUpload.emit($event)" data-billing-logo-file
          [attr.aria-label]="'profile.billing.logoUpload' | translate">
        <button mat-stroked-button type="button" (click)="logoInput.click()" [disabled]="uploadingLogo" data-billing-logo-upload>
          <mat-icon>image</mat-icon>{{ (logoId ? 'profile.billing.logoReplace' : 'profile.billing.logoUpload') | translate }}
        </button>
        @if (logoId) {
          <button mat-button type="button" (click)="logoRemove.emit()" [disabled]="removingFile" data-billing-logo-remove>{{ 'profile.billing.logoRemove' | translate }}</button>
        }
        <span class="hint">{{ 'profile.billing.logoHint' | translate }}</span>
        @if (logoId) {
          <mat-form-field appearance="outline" class="logo-option">
            <mat-label>{{ 'profile.billing.logoPlacement' | translate }}</mat-label>
            <mat-select formControlName="logoPlacement" data-billing-logo-placement>
              @for (placement of ['LEFT', 'CENTER', 'RIGHT']; track placement) {
                <mat-option [value]="placement">{{ 'profile.billing.logoPlacements.' + placement | translate }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
          <mat-form-field appearance="outline" class="logo-option">
            <mat-label>{{ 'profile.billing.logoSize' | translate }}</mat-label>
            <mat-select formControlName="logoSize" data-billing-logo-size>
              @for (size of ['SMALL', 'MEDIUM', 'LARGE']; track size) {
                <mat-option [value]="size">{{ 'profile.billing.logoSizes.' + size | translate }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
        }
      </div>
      <mat-form-field appearance="outline" class="font">
        <mat-label>{{ 'profile.billing.theme' | translate }}</mat-label>
        <mat-select formControlName="theme" data-billing-theme>
          @for (theme of themes; track theme) {
            <mat-option [value]="theme">{{ 'profile.billing.themes.' + theme | translate }}</mat-option>
          }
        </mat-select>
        <mat-hint>{{ 'profile.billing.themes.hint_' + (form.value.theme || 'SIMPLE') | translate }}</mat-hint>
      </mat-form-field>
      <mat-form-field appearance="outline" class="font">
        <mat-label>{{ 'profile.billing.font' | translate }}</mat-label>
        <mat-select formControlName="font" data-billing-font>
          <mat-option value="SANS">{{ 'profile.billing.fonts.SANS' | translate }}</mat-option>
          <mat-option value="SERIF">{{ 'profile.billing.fonts.SERIF' | translate }}</mat-option>
          @if (fontFamily) {
            <mat-option value="CUSTOM" data-billing-font-custom>{{ 'profile.billing.fonts.CUSTOM' | translate:{ family: fontFamily } }}</mat-option>
          }
        </mat-select>
      </mat-form-field>
      <div class="terms-file" data-billing-letterhead>
        <input #letterheadInput type="file" hidden accept="application/pdf" (change)="letterheadUpload.emit($event)" data-billing-letterhead-file
          [attr.aria-label]="'profile.billing.letterheadUpload' | translate">
        <button mat-stroked-button type="button" (click)="letterheadInput.click()" [disabled]="uploadingLetterhead" data-billing-letterhead-upload>
          <mat-icon>wallpaper</mat-icon>{{ (letterheadId ? 'profile.billing.letterheadReplace' : 'profile.billing.letterheadUpload') | translate }}
        </button>
        @if (letterheadId) {
          <button mat-button type="button" (click)="letterheadOpen.emit()" data-billing-letterhead-open>{{ 'profile.billing.termsFileOpen' | translate }}</button>
          <button mat-button type="button" (click)="letterheadRemove.emit()" [disabled]="removingFile" data-billing-letterhead-remove>{{ 'profile.billing.logoRemove' | translate }}</button>
        }
        <span class="hint">{{ 'profile.billing.letterheadHint' | translate }}</span>
      </div>
      @if (letterheadId) {
        <div class="letterhead-margins" data-billing-letterhead-margins>
          <mat-form-field appearance="outline">
            <mat-label>{{ 'profile.billing.letterheadTop' | translate }}</mat-label>
            <input matInput type="number" min="0" max="120" formControlName="letterheadTop" data-billing-letterhead-top>
            <span matTextSuffix>mm</span>
          </mat-form-field>
          <mat-form-field appearance="outline">
            <mat-label>{{ 'profile.billing.letterheadBottom' | translate }}</mat-label>
            <input matInput type="number" min="0" max="120" formControlName="letterheadBottom" data-billing-letterhead-bottom>
            <span matTextSuffix>mm</span>
          </mat-form-field>
          <span class="hint">{{ 'profile.billing.letterheadMarginsHint' | translate }}</span>
        </div>
      }
      <div class="font-upload" data-billing-font-upload>
        <input #fontInput type="file" hidden multiple accept=".ttf,.otf,font/ttf,font/otf" (change)="fontUpload.emit($event)" data-billing-font-file
          [attr.aria-label]="'profile.billing.fontUpload' | translate">
        <button mat-stroked-button type="button" (click)="fontInput.click()" [disabled]="uploadingFont" data-billing-font-pick>
          <mat-icon>font_download</mat-icon>{{ (fontFamily ? 'profile.billing.fontReplace' : 'profile.billing.fontUpload') | translate }}
        </button>
        @if (fontFamily) {
          <button mat-button type="button" (click)="fontRemove.emit()" [disabled]="removingFile" data-billing-font-remove>{{ 'profile.billing.logoRemove' | translate }}</button>
        }
        <span class="hint">{{ 'profile.billing.fontHint' | translate }}</span>
      </div>
      <div class="accent" data-billing-accent-row>
        <label for="billing-accent">{{ 'profile.billing.accentColor' | translate }}</label>
        <input id="billing-accent" type="color" [value]="form.value.accentColor || '#000000'" (input)="accentChange.emit($event)" data-billing-accent>
        <span class="accent-value">{{ form.value.accentColor || ('profile.billing.accentNone' | translate) }}</span>
        @if (form.value.accentColor) {
          <button mat-button type="button" (click)="accentClear.emit()" data-billing-accent-clear>{{ 'profile.billing.accentClear' | translate }}</button>
        }
        <span class="hint">{{ 'profile.billing.accentHint' | translate }}</span>
        @if (accentTooPale) {
          <span class="accent-error" role="alert" data-billing-accent-pale>{{ 'profile.billing.accentPale' | translate }}</span>
        }
      </div>
      <mat-form-field appearance="outline" class="full">
        <mat-label>{{ 'profile.billing.header' | translate }}</mat-label>
        <input matInput formControlName="header" maxlength="150" data-billing-header>
        <mat-hint>{{ 'profile.billing.headerHint' | translate }}</mat-hint>
      </mat-form-field>
      <mat-form-field appearance="outline" class="full">
        <mat-label>{{ 'profile.billing.footer' | translate }}</mat-label>
        <input matInput formControlName="footer" maxlength="200" data-billing-footer #footerZone (focus)="zoneFocus.emit({ name: 'footer', input: footerZone })">
        <mat-hint>{{ 'profile.billing.footerHint' | translate }}</mat-hint>
      </mat-form-field>
      <fieldset class="page-zones" data-billing-page-zones>
        <legend>{{ 'profile.billing.zones.title' | translate }}</legend>
        <p class="hint">{{ 'profile.billing.zones.hint' | translate:{ placeholders: zonePlaceholders } }}</p>
        <div class="zone-picker" role="group" [attr.aria-label]="'profile.billing.zones.insert' | translate" data-billing-zone-picker>
          <span class="hint">{{ 'profile.billing.zones.insert' | translate }}</span>
          @for (placeholder of zonePlaceholderList; track placeholder) {
            <button mat-stroked-button type="button" class="placeholder" (mousedown)="$event.preventDefault()" (click)="placeholderInsert.emit(placeholder)"
              [attr.data-billing-zone-insert]="placeholder">{{ placeholder }}</button>
          }
        </div>
        <div class="row">
          <mat-form-field appearance="outline" class="grow">
            <mat-label>{{ 'profile.billing.zones.footerCenter' | translate }}</mat-label>
            <input matInput formControlName="footerCenter" maxlength="200" data-billing-footer-center #footerCenterZone (focus)="zoneFocus.emit({ name: 'footerCenter', input: footerCenterZone })">
          </mat-form-field>
          <mat-form-field appearance="outline" class="grow">
            <mat-label>{{ 'profile.billing.zones.footerRight' | translate }}</mat-label>
            <input matInput formControlName="footerRight" maxlength="200" data-billing-footer-right #footerRightZone (focus)="zoneFocus.emit({ name: 'footerRight', input: footerRightZone })">
            <mat-hint>{{ 'profile.billing.zones.footerRightHint' | translate }}</mat-hint>
          </mat-form-field>
        </div>
        <div class="row">
          <mat-form-field appearance="outline" class="grow">
            <mat-label>{{ 'profile.billing.zones.headerLeft' | translate }}</mat-label>
            <input matInput formControlName="pageHeaderLeft" maxlength="200" data-billing-page-header-left #pageHeaderLeftZone (focus)="zoneFocus.emit({ name: 'pageHeaderLeft', input: pageHeaderLeftZone })">
          </mat-form-field>
          <mat-form-field appearance="outline" class="grow">
            <mat-label>{{ 'profile.billing.zones.headerRight' | translate }}</mat-label>
            <input matInput formControlName="pageHeaderRight" maxlength="200" data-billing-page-header-right #pageHeaderRightZone (focus)="zoneFocus.emit({ name: 'pageHeaderRight', input: pageHeaderRightZone })">
          </mat-form-field>
        </div>
      </fieldset>
      <div class="quote-style" data-billing-quote-style>
        <mat-checkbox [checked]="ownQuoteStyle" (change)="ownQuoteStyleChange.emit($event.checked)" data-billing-quote-own>
          {{ 'profile.billing.quoteOwn' | translate }}
        </mat-checkbox>
        @if (ownQuoteStyle) {
          <div class="quote-style-fields">
            <mat-form-field appearance="outline" class="font">
              <mat-label>{{ 'profile.billing.quoteTheme' | translate }}</mat-label>
              <mat-select formControlName="quoteTheme" data-billing-quote-theme>
                @for (theme of themes; track theme) {
                  <mat-option [value]="theme">{{ 'profile.billing.themes.' + theme | translate }}</mat-option>
                }
              </mat-select>
            </mat-form-field>
            <div class="accent">
              <label for="billing-quote-accent">{{ 'profile.billing.quoteAccent' | translate }}</label>
              <input id="billing-quote-accent" type="color" [value]="form.value.quoteAccentColor || form.value.accentColor || '#000000'"
                (input)="quoteAccentChange.emit($event)" data-billing-quote-accent>
              <span class="accent-value">{{ form.value.quoteAccentColor || ('profile.billing.quoteAccentSame' | translate) }}</span>
              @if (quoteAccentTooPale) {
                <span class="accent-error" role="alert" data-billing-quote-accent-pale>{{ 'profile.billing.accentPale' | translate }}</span>
              }
            </div>
          </div>
        }
      </div>
    </div>
  `
})
export class BillingDocumentStyleSectionComponent {
  @Input({ required: true }) form!: FormGroup;
  @Input() logoUrl: string | null = null;
  @Input() logoId: number | null = null;
  @Input() uploadingLogo = false;
  @Input() fontFamily: string | null = null;
  @Input() uploadingFont = false;
  @Input() uploadingLetterhead = false;
  @Input() removingFile = false;
  @Input() letterheadId: number | null = null;
  @Input() accentTooPale = false;
  @Input() ownQuoteStyle = false;
  @Input() quoteAccentTooPale = false;
  @Input() themes: readonly string[] = ['SIMPLE', 'MODERN', 'CLASSIC'];
  @Input() zonePlaceholderList: readonly string[] = [];
  @Input() zonePlaceholders = '';

  @Output() readonly logoUpload = new EventEmitter<Event>();
  @Output() readonly logoRemove = new EventEmitter<void>();
  @Output() readonly letterheadUpload = new EventEmitter<Event>();
  @Output() readonly letterheadOpen = new EventEmitter<void>();
  @Output() readonly letterheadRemove = new EventEmitter<void>();
  @Output() readonly fontUpload = new EventEmitter<Event>();
  @Output() readonly fontRemove = new EventEmitter<void>();
  @Output() readonly accentChange = new EventEmitter<Event>();
  @Output() readonly accentClear = new EventEmitter<void>();
  @Output() readonly ownQuoteStyleChange = new EventEmitter<boolean>();
  @Output() readonly quoteAccentChange = new EventEmitter<Event>();
  @Output() readonly zoneFocus = new EventEmitter<{
    name: 'footer' | 'footerCenter' | 'footerRight' | 'pageHeaderLeft' | 'pageHeaderRight';
    input: HTMLInputElement;
  }>();
  @Output() readonly placeholderInsert = new EventEmitter<string>();
}
